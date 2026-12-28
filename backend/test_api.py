import os
import json
import tempfile
import unittest
from unittest.mock import patch

_test_db_file = tempfile.NamedTemporaryFile(prefix="mymeals-test-", suffix=".db", delete=False)
_test_db_file.close()
os.environ["DATABASE_URL"] = f"sqlite:///{_test_db_file.name}"
os.environ["ENV"] = "development"

from fastapi.testclient import TestClient
from auth import verify_google_id_token

from main import app
from database import engine, Base, SessionLocal
from models import (
    AllergyIntoleranceRecord, GroceryItemRecord, HealthLogRecord, MealLogRecord,
    PantryItemRecord, PlannedMealRecord, User, UserPreference, WeeklyPlanRecord, UserPersona, PersonaFeedback
)

class BackendApiTests(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        Base.metadata.create_all(bind=engine)
        engine.echo = False

    def setUp(self):
        self.client = TestClient(app)
        network_patch = patch("requests.sessions.Session.request", side_effect=RuntimeError("outbound network disabled in tests"))
        network_patch.start()
        self.addCleanup(network_patch.stop)
        persona_patch = patch("routers.api.generate_persona", side_effect=RuntimeError("mock provider unavailable"))
        persona_patch.start()
        self.addCleanup(persona_patch.stop)
        with SessionLocal() as db:
            for model in (
                HealthLogRecord, MealLogRecord, AllergyIntoleranceRecord,
                PantryItemRecord, GroceryItemRecord, PlannedMealRecord, WeeklyPlanRecord,
                PersonaFeedback, UserPersona, UserPreference, User
            ):
                db.query(model).delete()
            db.commit()

    @classmethod
    def tearDownClass(cls):
        Base.metadata.drop_all(bind=engine)
        try:
            os.remove(_test_db_file.name)
        except OSError:
            pass

    def test_health_check(self):
        response = self.client.get("/health")
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json(), {"status": "healthy", "service": "mymeals-backend"})

    def test_debug_capture_records_only_active_model_prompts(self):
        import debug_prompts
        import plan_generation as pg
        from schemas import PersonaSummary

        class FakeResponse:
            def raise_for_status(self):
                pass

            def json(self):
                return {"choices": [{"message": {"content": json.dumps({
                    "food_preferences": ["Rice"], "routines": [], "uncertain_hypotheses": [],
                })}}]}

        debug_prompts.clear_prompts("debug-owner")
        with patch("plan_generation.load_openai_api_key", return_value="secret-key"), patch("plan_generation.requests.post", return_value=FakeResponse()):
            pg._request_openai_structured("private system", "private user", PersonaSummary, 100)
            self.assertEqual(debug_prompts.get_prompts("debug-owner"), [])
            token = debug_prompts.begin_capture("debug-owner", "/api/meal-ideas")
            try:
                pg._request_openai_structured("private system", "private user", PersonaSummary, 100)
                pg._request_openai_json("other system", "other user", 100)
            finally:
                debug_prompts.end_capture(token)
        records = debug_prompts.get_prompts("debug-owner")
        self.assertEqual(len(records), 2)
        self.assertEqual(records[0]["messages"], [{"role": "system", "content": "other system"}, {"role": "user", "content": "other user"}])
        self.assertEqual(records[1]["messages"], [{"role": "system", "content": "private system"}, {"role": "user", "content": "private user"}])
        self.assertNotIn("secret-key", json.dumps(records))
        self.assertEqual(debug_prompts.get_prompts("other-user"), [])
        debug_prompts.clear_prompts("debug-owner")

    def test_debug_prompts_expire(self):
        import debug_prompts

        debug_prompts.clear_prompts("expiry-test")
        token = debug_prompts.begin_capture("expiry-test", "/api/meal-ideas")
        try:
            with patch("debug_prompts.time", return_value=100):
                debug_prompts.capture_prompt("gpt-4o", "system", "user")
            with patch("debug_prompts.time", return_value=1899):
                self.assertEqual(len(debug_prompts.get_prompts("expiry-test")), 1)
            with patch("debug_prompts.time", return_value=1900):
                self.assertEqual(debug_prompts.get_prompts("expiry-test"), [])
        finally:
            debug_prompts.end_capture(token)

    def test_web_debug_prompts_are_opt_in_and_user_scoped(self):
        import debug_prompts
        from config import settings

        owner = "mock-token-debug-owner@example.com"
        other = "mock-token-debug-other@example.com"
        debug_prompts.clear_prompts("mock-debug-owner@example.com")
        debug_prompts.clear_prompts("mock-debug-other@example.com")
        self.client.cookies.set("user_session", owner)
        self.assertEqual(self.client.post("/api/pantry", json={"name": "Rice"}).status_code, 201)

        class FakeResponse:
            def raise_for_status(self):
                pass

            def json(self):
                return {"choices": [{"message": {"content": json.dumps({
                    "title": "Rice", "meal_type": "LUNCH", "summary": "Simple",
                    "ingredients": [{"name": "Rice", "quantity": "1 cup"}], "instructions": ["Cook"],
                    "estimated_calories": 200, "estimated_sugar_grams": 0, "estimated_protein_grams": 4,
                    "estimated_carbs_grams": 40, "estimated_fat_grams": 1, "rationale": "Pantry",
                })}}]}

        headers = {"X-MyMeals-Debug": "1"}
        with patch("plan_generation.load_openai_api_key", return_value="secret-key"), patch("plan_generation.requests.post", return_value=FakeResponse()) as post:
            off = self.client.post("/api/meal-ideas", json={"meal_type": "LUNCH"})
            self.assertEqual(off.status_code, 200, off.text)
            self.assertEqual(self.client.get("/api/debug/prompts", headers=headers).json()["prompts"], [])
            on = self.client.post("/api/meal-ideas", json={"meal_type": "LUNCH", "request": "Warm"}, headers=headers)
            self.assertEqual(on.status_code, 200, on.text)
            actual_messages = post.call_args.kwargs["json"]["messages"]

        result = self.client.get("/api/debug/prompts", headers=headers)
        self.assertEqual(result.status_code, 200)
        self.assertEqual(result.headers["cache-control"], "no-store")
        self.assertEqual(result.json()["prompts"][0]["messages"], actual_messages)
        self.assertNotIn("secret-key", result.text)
        self.assertEqual(self.client.get("/api/debug/prompts").status_code, 403)
        self.assertEqual(self.client.get("/api/debug/prompts", headers={**headers, "Origin": "https://untrusted.example"}).status_code, 403)
        self.client.cookies.set("user_session", other)
        self.assertEqual(self.client.get("/api/debug/prompts", headers=headers).json()["prompts"], [])
        self.client.cookies.set("user_session", owner)
        self.assertEqual(self.client.delete("/api/debug/prompts", headers=headers).status_code, 200)
        self.assertEqual(self.client.get("/api/debug/prompts", headers=headers).json()["prompts"], [])
        with patch.object(settings, "ENV", "production"):
            self.assertEqual(self.client.get("/api/debug/prompts", headers=headers).status_code, 404)
        self.client.cookies.clear()
        self.assertEqual(self.client.get("/api/debug/prompts", headers=headers).status_code, 401)

    def test_clear_checked_groceries_preserves_pantry_and_other_lists(self):
        owner = {"Authorization": "Bearer mock-token-clear-owner@example.com"}
        other = {"Authorization": "Bearer mock-token-clear-other@example.com"}
        archived = self.client.post("/api/plans", json={"week_start_date": 1, "groceries": [
            {"name": "Archived", "category": "Pantry"}]}, headers=owner).json()
        archived_id = archived["groceries"][0]["id"]
        self.assertEqual(self.client.post(f"/api/groceries/{archived_id}/purchase", json={"is_purchased": True}, headers=owner).status_code, 200)
        current = self.client.post("/api/plans", json={"week_start_date": 2, "groceries": [
            {"name": "Rice", "quantity": "1 bag", "category": "Pantry"},
            {"name": "Beans", "category": "Pantry"}]}, headers=owner).json()
        rice_id = next(item["id"] for item in current["groceries"] if item["name"] == "Rice")
        self.assertEqual(self.client.post(f"/api/groceries/{rice_id}/purchase", json={"is_purchased": True}, headers=owner).status_code, 200)
        other_plan = self.client.post("/api/plans", json={"week_start_date": 2, "groceries": [
            {"name": "Other", "category": "Pantry"}]}, headers=other).json()
        other_id = other_plan["groceries"][0]["id"]
        self.assertEqual(self.client.post(f"/api/groceries/{other_id}/purchase", json={"is_purchased": True}, headers=other).status_code, 200)
        self.client.cookies.set("user_session", "mock-token-clear-owner@example.com")
        self.assertIn('id="clear-checked"', self.client.get("/groceries").text)

        cleared = self.client.delete("/api/plans/current/groceries/checked", headers=owner)
        self.assertEqual(cleared.status_code, 200, cleared.text)
        self.assertEqual(cleared.json()["removed_ids"], [rice_id])
        self.assertEqual([item["name"] for item in self.client.get("/api/plans/current", headers=owner).json()["groceries"]], ["Beans"])
        self.assertEqual({item["name"] for item in self.client.get("/api/pantry", headers=owner).json()}, {"Archived", "Rice"})
        self.assertEqual(self.client.get("/api/plans/current", headers=other).json()["groceries"][0]["id"], other_id)
        with SessionLocal() as db:
            self.assertIsNotNone(db.get(GroceryItemRecord, archived_id))
        self.assertNotIn('id="clear-checked"', self.client.get("/groceries").text)
        self.assertEqual(self.client.delete("/api/plans/current/groceries/checked", headers=owner).json()["removed_ids"], [])
        self.client.cookies.clear()
        self.assertEqual(self.client.delete("/api/plans/current/groceries/checked").status_code, 401)

    def test_purchase_transfers_to_pantry_once(self):
        headers = {"Authorization": "Bearer mock-token-transfer@example.com"}
        plan = self.client.post("/api/plans", json={
            "week_start_date": 1,
            "groceries": [{"name": "Rice", "quantity": "1 bag", "category": "Pantry"}],
        }, headers=headers).json()
        item_id = plan["groceries"][0]["id"]
        for checked in (True, False, True):
            response = self.client.patch(f"/api/groceries/{item_id}", json={"is_purchased": checked}, headers=headers)
            self.assertEqual(response.status_code, 200, response.text)
        pantry = self.client.get("/api/pantry", headers=headers).json()
        self.assertEqual([(item["name"], item["quantity"]) for item in pantry], [("Rice", "1 bag")])

    def test_inventory_migration_preserves_checked_history(self):
        from sqlalchemy import create_engine, text
        from main import migrate_inventory
        legacy = create_engine("sqlite:///:memory:")
        with legacy.begin() as connection:
            connection.execute(text("CREATE TABLE grocery_items (id INTEGER PRIMARY KEY, is_purchased BOOLEAN)"))
            connection.execute(text("CREATE TABLE pantry_items (id INTEGER PRIMARY KEY)"))
            connection.execute(text("INSERT INTO grocery_items VALUES (1, 1), (2, 0)"))
            connection.execute(text("INSERT INTO pantry_items VALUES (1)"))
        migrate_inventory(legacy)
        migrate_inventory(legacy)
        with legacy.connect() as connection:
            self.assertEqual(connection.execute(text("SELECT transferred_to_pantry FROM grocery_items ORDER BY id")).scalars().all(), [1, 0])
            self.assertEqual(connection.execute(text("SELECT is_manual FROM grocery_items ORDER BY id")).scalars().all(), [0, 0])
            self.assertEqual(connection.execute(text("SELECT version FROM pantry_items")).scalar_one(), 1)
        legacy.dispose()

    def test_purchase_duplicate_requires_current_version_and_is_scoped(self):
        headers = {"Authorization": "Bearer mock-token-conflict@example.com"}
        other = {"Authorization": "Bearer mock-token-other@example.com"}
        pantry = self.client.post("/api/pantry", json={"name": "Rice", "quantity": "2 bags"}, headers=headers).json()
        plan = self.client.post("/api/plans", json={"week_start_date": 1, "groceries": [
            {"name": "rice", "quantity": "1 bag", "category": "Pantry"}]}, headers=headers).json()
        item_id = plan["groceries"][0]["id"]
        path = f"/api/groceries/{item_id}/purchase"
        self.assertEqual(self.client.post(path, json={"is_purchased": True}, headers=other).status_code, 404)
        conflict = self.client.post(path, json={"is_purchased": True}, headers=headers)
        self.assertEqual(conflict.status_code, 409)
        self.assertEqual(conflict.json()["detail"]["purchase_quantity"], "1 bag")
        self.assertEqual(self.client.get("/api/plans/current", headers=headers).json()["groceries"][0]["is_purchased"], False)
        self.client.patch(f"/api/pantry/{pantry['id']}", json={"quantity": "3 bags"}, headers=headers)
        confirmation = {"is_purchased": True, "final_quantity": "4 bags", "pantry_item_id": pantry["id"], "pantry_version": pantry["version"], "purchase_quantity": "1 bag"}
        stale = self.client.post(path, json=confirmation, headers=headers)
        self.assertEqual(stale.status_code, 409)
        confirmation["pantry_version"] = stale.json()["detail"]["pantry_item"]["version"]
        self.assertEqual(self.client.post(path, json=confirmation, headers=headers).status_code, 200)
        self.assertEqual(self.client.get("/api/pantry", headers=headers).json()[0]["quantity"], "4 bags")
        self.assertEqual(self.client.get("/api/pantry", headers=other).json(), [])
        self.assertEqual(self.client.post("/api/plans", json={"week_start_date": 1, "groceries": [{"name": "Milk", "is_purchased": True}]}, headers=headers).status_code, 409)

    def test_purchase_confirmation_detects_changed_grocery_quantity(self):
        headers = {"Authorization": "Bearer mock-token-quantityrace@example.com"}
        self.client.post("/api/pantry", json={"name": "Rice", "quantity": "2 bags"}, headers=headers)
        plan = self.client.post("/api/plans", json={"week_start_date": 1, "groceries": [{"name": "Rice", "quantity": "1 bag"}]}, headers=headers).json()
        item_id = plan["groceries"][0]["id"]
        path = f"/api/groceries/{item_id}"
        conflict = self.client.patch(path, json={"is_purchased": True}, headers=headers).json()["detail"]
        self.client.patch(path, json={"quantity": "2 bags"}, headers=headers)
        confirmation = {"is_purchased": True, "final_quantity": "3 bags", "pantry_item_id": conflict["pantry_item"]["id"],
                        "pantry_version": conflict["pantry_item"]["version"], "purchase_quantity": conflict["purchase_quantity"]}
        stale = self.client.patch(path, json=confirmation, headers=headers)
        self.assertEqual(stale.status_code, 409)
        self.assertEqual(stale.json()["detail"]["purchase_quantity"], "2 bags")
        self.assertEqual(self.client.get("/api/pantry", headers=headers).json()[0]["quantity"], "2 bags")

    def test_plan_save_rejects_checked_imports_without_changing_inventory(self):
        headers = {"Authorization": "Bearer mock-token-planimport@example.com"}
        saved = self.client.post("/api/plans", json={"week_start_date": 1, "groceries": [
            {"name": "Rice", "quantity": "1 bag"}]}, headers=headers)
        self.assertEqual(saved.status_code, 200, saved.text)
        item_id = saved.json()["groceries"][0]["id"]
        purchase = self.client.post(f"/api/groceries/{item_id}/purchase", json={"is_purchased": True}, headers=headers)
        self.assertEqual(purchase.status_code, 200, purchase.text)
        original_plan = self.client.get("/api/plans/current", headers=headers).json()
        original_pantry = self.client.get("/api/pantry", headers=headers).json()

        for transferred in (False, True):
            with self.subTest(transferred=transferred):
                imported = original_plan.copy()
                imported["groceries"] = [dict(original_plan["groceries"][0], transferred_to_pantry=transferred)]
                response = self.client.post("/api/plans", json=imported, headers=headers)
                self.assertEqual(response.status_code, 409, response.text)
                self.assertEqual(self.client.get("/api/plans/current", headers=headers).json(), original_plan)
                self.assertEqual(self.client.get("/api/pantry", headers=headers).json(), original_pantry)

        forged = self.client.post("/api/plans", json={"week_start_date": 2, "groceries": [
            {"name": "Milk", "quantity": "1 carton", "transferred_to_pantry": True}]}, headers=headers)
        self.assertEqual(forged.status_code, 200, forged.text)
        item = forged.json()["groceries"][0]
        self.assertFalse(item["transferred_to_pantry"])
        checked = self.client.post(f"/api/groceries/{item['id']}/purchase", json={"is_purchased": True}, headers=headers)
        self.assertEqual(checked.status_code, 200, checked.text)
        self.assertEqual({item["name"] for item in self.client.get("/api/pantry", headers=headers).json()}, {"Rice", "Milk"})

    def test_concurrent_checkoff_transfers_only_once(self):
        from concurrent.futures import ThreadPoolExecutor
        from threading import Barrier
        headers = {"Authorization": "Bearer mock-token-concurrent@example.com"}
        plan = self.client.post("/api/plans", json={"week_start_date": 1, "groceries": [{"name": "Rice", "quantity": "1 bag"}]}, headers=headers).json()
        path = f"/api/groceries/{plan['groceries'][0]['id']}/purchase"
        barrier = Barrier(2)
        def purchase():
            barrier.wait(timeout=5)
            with TestClient(app) as client:
                return client.post(path, json={"is_purchased": True}, headers=headers).status_code
        with ThreadPoolExecutor(max_workers=2) as pool:
            statuses = list(pool.map(lambda _: purchase(), range(2)))
        self.assertEqual(statuses, [200, 200])
        self.assertEqual([(item["name"], item["quantity"]) for item in self.client.get("/api/pantry", headers=headers).json()], [("Rice", "1 bag")])

    def test_purchase_rolls_back_on_pantry_write_failure(self):
        from sqlalchemy import event
        from sqlalchemy.orm import Session
        headers = {"Authorization": "Bearer mock-token-rollback@example.com"}
        plan = self.client.post("/api/plans", json={"week_start_date": 1, "groceries": [{"name": "Rice", "quantity": "1 bag"}]}, headers=headers).json()
        item_id = plan["groceries"][0]["id"]
        def fail_pantry(session, flush_context, instances):
            if any(isinstance(record, PantryItemRecord) for record in session.new):
                raise RuntimeError("simulated pantry failure")
        event.listen(Session, "before_flush", fail_pantry)
        try:
            with TestClient(app, raise_server_exceptions=False) as client:
                response = client.post(f"/api/groceries/{item_id}/purchase", json={"is_purchased": True}, headers=headers)
            self.assertEqual(response.status_code, 500)
        finally:
            event.remove(Session, "before_flush", fail_pantry)
        item = self.client.get("/api/plans/current", headers=headers).json()["groceries"][0]
        self.assertFalse(item["is_purchased"])
        self.assertFalse(item["transferred_to_pantry"])
        self.assertEqual(self.client.get("/api/pantry", headers=headers).json(), [])

    def test_legacy_grocery_patch_requires_duplicate_confirmation(self):
        headers = {"Authorization": "Bearer mock-token-legacycheck@example.com"}
        self.client.post("/api/pantry", json={"name": "Rice", "quantity": "2 bags"}, headers=headers)
        self.client.post("/api/plans", json={"week_start_date": 1, "groceries": [{"name": "Rice", "quantity": "1 bag"}]}, headers=headers)
        result = self.client.patch("/api/plans/current/groceries", json={"name": "Rice", "category": "Pantry", "is_purchased": True}, headers=headers)
        self.assertEqual(result.status_code, 409)
        self.assertEqual(result.json()["detail"]["code"], "pantry_confirmation_required")
        self.assertFalse(self.client.get("/api/plans/current", headers=headers).json()["groceries"][0]["is_purchased"])

    def test_persona_failure_retry_and_owner_isolation(self):
        from schemas import PersonaSummary
        headers = {"Authorization": "Bearer mock-token-persona@example.com"}
        other = {"Authorization": "Bearer mock-token-persona-other@example.com"}
        summary = PersonaSummary(food_preferences=["Rice"], routines=["Lunch"], uncertain_hypotheses=[])
        with patch("routers.api.generate_persona", return_value=summary):
            self.assertEqual(self.client.put("/api/user/preferences", json={"custom_notes": "Original", "persona": {"food_preferences": ["injected"]}}, headers=headers).status_code, 200)
        ready = self.client.get("/api/user/persona", headers=headers).json()
        self.assertEqual(ready["status"], "ready")
        self.assertEqual(ready["summary"]["food_preferences"], ["Rice"])
        failed = self.client.post("/api/user/persona/feedback", json={"text": "More beans"}, headers=headers)
        self.assertEqual(failed.status_code, 200)
        self.assertEqual(failed.json()["status"], "error")
        self.assertEqual(failed.json()["summary"], ready["summary"])
        self.assertEqual(self.client.get("/api/user/preferences", headers=headers).json()["custom_notes"], "Original")
        self.assertEqual(self.client.get("/api/user/persona/feedback", headers=headers).json()[0]["text"], "More beans")
        self.assertEqual(self.client.get("/api/user/persona/feedback", headers=other).json(), [])
        self.assertEqual(self.client.get("/api/user/persona", headers=other).json()["summary"], None)
        self.assertEqual(self.client.put("/api/user/persona", json={"summary": {}}, headers=headers).status_code, 405)
        with patch("routers.api.generate_persona", return_value=summary) as generate:
            retried = self.client.post("/api/user/persona/retry", headers=headers)
        self.assertEqual(retried.json()["status"], "ready")
        self.assertEqual(generate.call_args.args[2], ["More beans"])

    def test_persona_generation_includes_saved_details_and_latest_feedback(self):
        from types import SimpleNamespace
        import plan_generation as pg
        from schemas import PersonaSummary

        preferences = SimpleNamespace(primary_goal="Balanced", native_cuisine="Indian", staple_foods="Rice",
                                      typical_ingredients="Lentils", custom_notes="Mild food", daily_calories=2200,
                                      max_grocery_items=20, venue_search_area="Seattle")
        summary = PersonaSummary(food_preferences=["Prefers spicy food"], routines=[], uncertain_hypotheses=[])
        with patch("plan_generation._request_openai_structured", return_value=summary) as request:
            self.assertEqual(pg.generate_persona(preferences, "Active allergies: peanuts", ["I now prefer spicy food"]), summary)
        prompt = request.call_args.args[1]
        for expected in ("Indian", "Rice", "Lentils", "2200", "20", "Seattle", "peanuts", "I now prefer spicy food", "supersede"):
            self.assertIn(expected, prompt)

    def test_preference_save_survives_failed_persona_refresh(self):
        from schemas import PersonaSummary
        headers = {"Authorization": "Bearer mock-token-preffailure@example.com"}
        summary = PersonaSummary(food_preferences=["Earlier"], routines=[], uncertain_hypotheses=[])
        with patch("routers.api.generate_persona", return_value=summary):
            self.client.put("/api/user/preferences", json={"custom_notes": "Earlier"}, headers=headers)
        response = self.client.put("/api/user/preferences", json={"custom_notes": "New preference"}, headers=headers)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["custom_notes"], "New preference")
        persona = self.client.get("/api/user/persona", headers=headers).json()
        self.assertEqual(persona["status"], "error")
        self.assertEqual(persona["summary"]["food_preferences"], ["Earlier"])
        self.assertLess(persona["generated_revision"], persona["source_revision"])

    def test_grocery_prompt_prioritizes_persona_and_allergies(self):
        import plan_generation as pg
        from schemas import PersonaSummary
        headers = {"Authorization": "Bearer mock-token-basketpersona@example.com"}
        self.client.post("/api/allergies", json={"allergen": "Sesame"}, headers=headers)
        summary = PersonaSummary(food_preferences=["Likes grains"], routines=[], uncertain_hypotheses=[])
        with patch("routers.api.generate_persona", return_value=summary):
            self.client.put("/api/user/preferences", json={"custom_notes": "No sesame"}, headers=headers)
        response = pg._BasketResponse(summary="List", groceries=[pg._BasketItem(name="Rice", quantity="1 bag", category="Pantry")])
        with patch("plan_generation.load_openai_api_key", return_value="mock"), patch("plan_generation._request_openai_structured", return_value=response) as structured:
            result = self.client.post("/api/plans/generate", json={"force_regenerate": True}, headers=headers)
        self.assertEqual(result.status_code, 200, result.text)
        prompt = structured.call_args.args[1]
        self.assertIn("Likes grains", prompt)
        self.assertIn("Sesame", prompt)
        self.assertIn("No sesame", prompt)
        self.assertIn("supersedes conflicting legacy food details", prompt)
        self.assertIn("active allergies always override", prompt)

    def test_persona_discards_response_for_old_revision(self):
        from schemas import PersonaSummary
        from routers.api import _mark_persona_changed
        headers = {"Authorization": "Bearer mock-token-revision@example.com"}
        results = []
        def generate(preferences, history, feedback):
            results.append(preferences.custom_notes)
            if len(results) == 1:
                with SessionLocal() as db:
                    user = db.query(User).filter(User.email == "revision@example.com").one()
                    pref = db.query(UserPreference).filter(UserPreference.user_id == user.id).one()
                    pref.custom_notes = "Newer"
                    _mark_persona_changed(db, user)
                    db.commit()
            return PersonaSummary(food_preferences=[preferences.custom_notes], routines=[], uncertain_hypotheses=[])
        with patch("routers.api.generate_persona", side_effect=generate):
            self.client.put("/api/user/preferences", json={"custom_notes": "Older"}, headers=headers)
        persona = self.client.get("/api/user/persona", headers=headers).json()
        self.assertEqual(results, ["Older", "Newer"])
        self.assertEqual(persona["summary"]["food_preferences"], ["Newer"])
        self.assertEqual(persona["source_revision"], persona["generated_revision"])

    def test_meal_idea_uses_pantry_exact_matching_and_has_no_side_effects(self):
        import plan_generation as pg
        from schemas import MealIdeaDto, MealIdeaIngredient
        headers = {"Authorization": "Bearer mock-token-ideas@example.com"}
        self.assertEqual(self.client.post("/api/meal-ideas", json={"meal_type": "LUNCH"}, headers=headers).json()["detail"]["code"], "empty_pantry")
        self.client.post("/api/pantry", json={"name": "Rice", "quantity": "1 bag"}, headers=headers)
        self.client.post("/api/allergies", json={"allergen": "Peanuts"}, headers=headers)
        self.client.post("/api/meal-logs", json={"title": "Old meal"}, headers=headers)
        idea = MealIdeaDto(title="Rice bowl", meal_type="LUNCH", summary="Simple", ingredients=[{"name": "Rice", "quantity": "1 cup"}], instructions=["Cook"], estimated_calories=200, estimated_sugar_grams=0, estimated_protein_grams=4, estimated_carbs_grams=40, estimated_fat_grams=1, rationale="Pantry")
        bad = idea.model_copy(update={"ingredients": [MealIdeaIngredient(name="Rice flour", quantity="1 cup")]})
        with patch("plan_generation._request_openai_structured", side_effect=[bad, idea]) as structured:
            response = self.client.post("/api/meal-ideas", json={"meal_type": "LUNCH", "request": "Warm"}, headers=headers)
        self.assertEqual(response.status_code, 200, response.text)
        self.assertEqual(structured.call_count, 2)
        prompt = structured.call_args.args[1]
        for value in ("Rice", "Peanuts", "Old meal", "Warm", "authoritative"):
            self.assertIn(value.lower(), prompt.lower())
        self.assertIn("prioritize and satisfy this request", prompt)
        self.assertIn("user request supersedes conflicting persona food preferences", prompt)
        self.assertEqual(len(self.client.get("/api/meal-logs", headers=headers).json()), 1)
        self.assertEqual(self.client.get("/api/pantry", headers=headers).json()[0]["quantity"], "1 bag")
        with patch("plan_generation._request_openai_structured", return_value=bad) as structured:
            self.assertEqual(self.client.post("/api/meal-ideas", json={"meal_type": "LUNCH"}, headers=headers).status_code, 502)
        self.assertEqual(structured.call_count, 2)

    def test_persona_and_idea_prompts_use_scoped_context_with_authority(self):
        from schemas import PersonaSummary, MealIdeaDto
        headers = {"Authorization": "Bearer mock-token-context@example.com"}
        other = {"Authorization": "Bearer mock-token-context-other@example.com"}
        self.client.post("/api/pantry", json={"name": "Rice"}, headers=headers)
        self.client.post("/api/allergies", json={"allergen": "Sesame"}, headers=headers)
        self.client.post("/api/health-logs", json={"feedback_notes": "User health note", "energy_level": 2}, headers=headers)
        self.client.post("/api/meal-logs", json={"title": "Private other meal"}, headers=other)
        persona = PersonaSummary(food_preferences=["Likes rice"], routines=[], uncertain_hypotheses=["Possibly prefers warm meals"])
        with patch("routers.api.generate_persona", return_value=persona) as generate:
            self.client.post("/api/user/persona/feedback", json={"text": "My note"}, headers=headers)
        self.assertIn("User health note", generate.call_args.args[1])
        self.assertNotIn("Private other meal", generate.call_args.args[1])
        idea = MealIdeaDto(title="Rice", meal_type="DINNER", summary="Simple", ingredients=[{"name": "Rice", "quantity": "1 cup"}], instructions=["Cook"], estimated_calories=200, estimated_sugar_grams=0, estimated_protein_grams=4, estimated_carbs_grams=40, estimated_fat_grams=1, rationale="Pantry")
        with patch("plan_generation._request_openai_structured", return_value=idea) as structured:
            response = self.client.post("/api/meal-ideas", json={"meal_type": "DINNER"}, headers=headers)
        self.assertEqual(response.status_code, 200)
        prompt = structured.call_args.args[1]
        self.assertIn("Likes rice", prompt)
        self.assertIn("Sesame", prompt)
        self.assertIn("User health note", prompt)
        self.assertIn("Active allergies are authoritative over the persona", prompt)
        self.assertIn("persona supersedes", prompt)
        self.assertNotIn("Private other meal", prompt)

    def test_persona_settings_feedback_reaches_consumers_and_failed_refresh_falls_back(self):
        import plan_generation as pg
        from schemas import PersonaSummary

        token = "mock-token-personasettings@example.com"
        headers = {"Authorization": f"Bearer {token}"}
        old = PersonaSummary(food_preferences=["Mild food"], routines=[], uncertain_hypotheses=[])
        current = PersonaSummary(food_preferences=["Spicy food"], routines=[], uncertain_hypotheses=[],
                                 max_grocery_items=5, venue_search_area="Portland, OR")
        with patch("routers.api.generate_persona", return_value=old):
            self.client.put("/api/user/preferences", json={"custom_notes": "Mild food", "max_grocery_items": 12,
                                                          "venue_search_area": "Seattle, WA"}, headers=headers)
        self.client.post("/api/allergies", json={"allergen": "Sesame"}, headers=headers)
        with patch("routers.api.generate_persona", return_value=current) as generate:
            self.client.post("/api/user/persona/feedback", json={"text": "Prefer spicy food"}, headers=headers)
            ready = self.client.post("/api/user/persona/feedback", json={"text": "Limit groceries to 5; search Portland, OR"}, headers=headers)
        self.assertEqual(generate.call_args.args[2], ["Limit groceries to 5; search Portland, OR", "Prefer spicy food"])
        self.assertIn('Previous generated persona (baseline only)', generate.call_args.args[1])
        self.assertIn('Spicy food', generate.call_args.args[1])
        self.assertEqual(ready.json()["summary"]["max_grocery_items"], 5)
        self.assertEqual(ready.json()["summary"]["venue_search_area"], "Portland, OR")
        self.assertEqual(self.client.get("/api/user/persona", headers=headers).json()["effective_max_grocery_items"], 5)

        basket = pg._BasketResponse(summary="List", groceries=[
            pg._BasketItem(name=f"Item {number}", quantity="1", category="Pantry") for number in range(8)
        ])
        with patch("plan_generation.load_openai_api_key", return_value="mock"), patch("plan_generation._request_openai_structured", return_value=basket) as structured:
            response = self.client.post("/api/plans/generate", json={"force_regenerate": True}, headers=headers)
        self.assertEqual(response.status_code, 200, response.text)
        self.assertEqual(len(response.json()["groceries"]), 8)
        prompt = structured.call_args.args[1]
        for expected in ("limit of 5 distinct items", "Pantry", "Spices", "Spicy food", "Mild food", "Sesame", "supersedes", "active allergies always override"):
            self.assertIn(expected, prompt)
        self.client.cookies.set("user_session", token)
        self.assertIn("limit 5", self.client.get("/groceries").text)

        self.client.post("/api/plans", json={"week_start_date": 1, "meals": [
            {"day_of_week": 1, "meal_type": "DINNER", "title": "Rice"}]}, headers=headers)
        with patch("routers.api.search_places", return_value=[]) as search, patch("routers.api.make_order_ideas", return_value=[]) as ideas:
            response = self.client.post("/api/plans/current/meals/1/dinner/eating-out", json={}, headers=headers)
        self.assertEqual(response.json()["search_area"], "Portland, OR")
        self.assertEqual(search.call_args.args[2], "Portland, OR")
        self.assertEqual(ideas.call_args.args[2], ["Sesame"])
        self.assertEqual(ideas.call_args.args[4]["food_preferences"], ["Spicy food"])

        failed = self.client.post("/api/user/persona/feedback", json={"text": "Another note"}, headers=headers)
        self.assertEqual(failed.json()["status"], "error")
        self.assertEqual(failed.json()["summary"]["max_grocery_items"], 5)
        self.assertEqual(self.client.get("/api/user/persona", headers=headers).json()["effective_max_grocery_items"], 12)
        self.assertIn("limit 12", self.client.get("/groceries").text)
        with patch("routers.api.search_places", return_value=[]) as search, patch("routers.api.make_order_ideas", return_value=[]):
            response = self.client.post("/api/plans/current/meals/1/dinner/eating-out", json={}, headers=headers)
        self.assertEqual(response.json()["search_area"], "Seattle, WA")
        self.assertEqual(search.call_args.args[2], "Seattle, WA")
        preferences = self.client.get("/api/user/preferences", headers=headers).json()
        self.assertEqual((preferences["custom_notes"], preferences["max_grocery_items"], preferences["venue_search_area"]),
                         ("Mild food", 12, "Seattle, WA"))
        self.assertEqual(len(self.client.get("/api/user/persona/feedback", headers=headers).json()), 3)
        self.assertEqual([item["allergen"] for item in self.client.get("/api/allergies", headers=headers).json()], ["Sesame"])

    def test_persona_summary_legacy_api_and_setting_validation(self):
        from pydantic import ValidationError
        from schemas import PersonaSummary
        from plan_generation import persona_setting
        from types import SimpleNamespace

        headers = {"Authorization": "Bearer mock-token-legacy-persona@example.com"}
        self.client.put("/api/user/preferences", json={"max_grocery_items": 15, "venue_search_area": "Seattle"}, headers=headers)
        with SessionLocal() as db:
            user = db.query(User).filter(User.email == "legacy-persona@example.com").one()
            record = db.query(UserPersona).filter(UserPersona.user_id == user.id).one()
            record.summary = {"food_preferences": ["Rice"], "routines": [], "uncertain_hypotheses": []}
            record.status = "ready"
            record.generated_revision = record.source_revision
            db.commit()
        summary = self.client.get("/api/user/persona", headers=headers).json()["summary"]
        self.assertEqual(summary["food_preferences"], ["Rice"])
        self.assertIsNone(summary["max_grocery_items"])
        self.assertIsNone(summary["venue_search_area"])
        self.client.cookies.set("user_session", "mock-token-legacy-persona@example.com")
        self.assertIn("limit 15", self.client.get("/groceries").text)

        legacy = SimpleNamespace(max_grocery_items=15, venue_search_area="Seattle")
        for bad in (True, "5", 4, 201, 5.5):
            with self.subTest(bad=bad):
                with self.assertRaises(ValidationError):
                    PersonaSummary(food_preferences=[], routines=[], uncertain_hypotheses=[], max_grocery_items=bad)
                self.assertEqual(persona_setting({"max_grocery_items": bad}, legacy, "max_grocery_items"), 15)
        self.assertEqual(persona_setting({"venue_search_area": "x" * 256}, legacy, "venue_search_area"), "Seattle")
        self.assertIsNone(persona_setting({"max_grocery_items": None}, legacy, "max_grocery_items"))
        self.assertIsNone(persona_setting({"venue_search_area": None}, legacy, "venue_search_area"))
        self.assertEqual(persona_setting({"venue_search_area": "  Portland  "}, legacy, "venue_search_area"), "Portland")

    def test_persona_explicit_clear_and_revision_mismatch(self):
        import plan_generation as pg
        from schemas import PersonaSummary

        token = "mock-token-personaclear@example.com"
        headers = {"Authorization": f"Bearer {token}"}
        self.client.put("/api/user/preferences", json={"max_grocery_items": 5, "venue_search_area": "Seattle"}, headers=headers)
        cleared = PersonaSummary(food_preferences=[], routines=[], uncertain_hypotheses=[],
                                 max_grocery_items=None, venue_search_area=None)
        with patch("routers.api.generate_persona", return_value=cleared):
            self.client.post("/api/user/persona/feedback", json={"text": "Clear my limit and search area"}, headers=headers)
        self.assertIsNone(self.client.get("/api/user/persona", headers=headers).json()["effective_max_grocery_items"])
        basket = pg._BasketResponse(summary="List", groceries=[
            pg._BasketItem(name=f"Item {number}", quantity="1", category="Pantry") for number in range(8)
        ])
        with patch("plan_generation.load_openai_api_key", return_value="mock"), patch("plan_generation._request_openai_structured", return_value=basket):
            response = self.client.post("/api/plans/generate", json={"force_regenerate": True}, headers=headers)
        self.assertEqual(len(response.json()["groceries"]), 8)
        self.client.cookies.set("user_session", token)
        self.assertNotIn("limit 5", self.client.get("/groceries").text)
        self.client.post("/api/plans", json={"week_start_date": 1, "meals": [
            {"day_of_week": 1, "meal_type": "DINNER", "title": "Rice"}]}, headers=headers)
        with patch("routers.api.search_places") as search:
            response = self.client.post("/api/plans/current/meals/1/dinner/eating-out", json={}, headers=headers)
        self.assertEqual(response.status_code, 400)
        search.assert_not_called()

        with SessionLocal() as db:
            user = db.query(User).filter(User.email == "personaclear@example.com").one()
            record = db.query(UserPersona).filter(UserPersona.user_id == user.id).one()
            record.source_revision += 1
            db.commit()
        self.assertIn("limit 5", self.client.get("/groceries").text)
        with patch("routers.api.search_places", return_value=[]) as search, patch("routers.api.make_order_ideas", return_value=[]):
            response = self.client.post("/api/plans/current/meals/1/dinner/eating-out", json={}, headers=headers)
        self.assertEqual(response.json()["search_area"], "Seattle")
        self.assertEqual(search.call_args.args[2], "Seattle")

    def test_grocery_to_meals_uses_current_persona_and_allergies(self):
        from schemas import PersonaSummary

        headers = {"Authorization": "Bearer mock-token-personaplanning@example.com"}
        self.client.post("/api/allergies", json={"allergen": "Sesame"}, headers=headers)
        persona = PersonaSummary(food_preferences=["Spicy food"], routines=[], uncertain_hypotheses=[])
        with patch("routers.api.generate_persona", return_value=persona):
            self.client.put("/api/user/preferences", json={"custom_notes": "Mild food"}, headers=headers)
        self.client.post("/api/plans", json={"week_start_date": 1, "groceries": [{"name": "Rice"}]}, headers=headers)
        fake = self.fake_meals()
        with patch("plan_generation.load_openai_api_key", return_value="mock"), patch("plan_generation._request_openai_structured", side_effect=fake):
            response = self.client.post("/api/plans/current/plan-meals", headers=headers)
        self.assertEqual(response.status_code, 200, response.text)
        for prompt in fake.state["calls"]:
            for expected in ("Spicy food", "Mild food", "Sesame", "supersedes", "active allergies always override"):
                self.assertIn(expected, prompt)

    def test_web_index(self):
        response = self.client.get("/")
        self.assertEqual(response.status_code, 200)
        self.assertIn("Welcome to MyMeals", response.text)

    def test_health_page_receives_only_owner_meals_and_active_allergies(self):
        from routers import web

        token = "mock-token-health-page@example.com"
        headers = {"Authorization": f"Bearer {token}"}
        other = {"Authorization": "Bearer mock-token-other-health@example.com"}
        owner_meal = self.client.post("/api/meal-logs", json={"title": "Owner meal"}, headers=headers).json()
        other_meal = self.client.post("/api/meal-logs", json={"title": "Other meal"}, headers=other).json()
        self.client.post("/api/allergies", json={"allergen": "Sesame", "severity": "SUSPECTED"}, headers=headers)
        self.client.post("/api/allergies", json={"allergen": "Inactive", "is_active": False}, headers=headers)
        self.client.post("/api/allergies", json={"allergen": "Other allergy"}, headers=other)
        self.client.cookies.set("user_session", token)

        with patch.object(web.templates, "TemplateResponse", wraps=web.templates.TemplateResponse) as render:
            response = self.client.get("/health-checkins")
        self.assertEqual(response.status_code, 200)
        context = render.call_args.kwargs["context"]
        self.assertEqual([meal.title for meal in context["meals"]], ["Owner meal"])
        self.assertEqual([allergy.allergen for allergy in context["allergies"]], ["Sesame"])
        selected = self.client.get(f"/health-checkins?meal_id={owner_meal['id']}")
        self.assertIn(f'value="{owner_meal["id"]}" selected', selected.text)
        self.assertIn("healthDialog.showModal()", selected.text)
        foreign = self.client.get(f"/health-checkins?meal_id={other_meal['id']}")
        self.assertNotIn(f'value="{other_meal["id"]}" selected', foreign.text)
        self.assertIn(f'/health-checkins?meal_id={owner_meal["id"]}', self.client.get("/meals").text)

    def test_health_and_allergies_show_android_equivalent_fields_and_actions(self):
        token = "mock-token-health-parity@example.com"
        headers = {"Authorization": f"Bearer {token}"}
        meal = self.client.post("/api/meal-logs", json={"title": "Lunch", "ingredients": ["beans"]}, headers=headers).json()
        allergy = self.client.post("/api/allergies", json={"allergen": "Sesame", "severity": "SUSPECTED", "detected_reason": "Possible reaction"}, headers=headers).json()
        response = self.client.post("/api/health-logs", json={
            "meal_log_id": meal["id"], "meal_title": "Lunch", "energy_level": 2,
            "digestion_status": "Cramps", "blood_sugar_status": "High Spike", "blood_sugar_value": 145,
            "weight": 160, "symptoms": ["Nausea"], "feedback_notes": "After lunch",
        }, headers=headers)
        self.assertEqual(response.status_code, 201, response.text)
        self.client.cookies.set("user_session", token)
        page = self.client.get("/health-checkins")
        self.assertEqual(page.status_code, 200)
        for expected in ("Tracked Allergies &amp; Intolerances", "Post-Meal Health Responses", "Confirm exclusion",
                         "Dismiss", "Possible reaction", "Lunch", "High Spike", "145.0", "160.0", "Nausea",
                         "After lunch", 'id="health-meal"', 'id="health-glucose"', 'id="health-weight"',
                         'value="Headache"', 'value="Diarrhea"', "/api/allergies/analyze"):
            self.assertIn(expected, page.text)

        confirmed = self.client.patch(f"/api/allergies/{allergy['id']}", json={"severity": "CONFIRMED"}, headers=headers)
        self.assertEqual(confirmed.json()["severity"], "CONFIRMED")
        confirmed_page = self.client.get("/health-checkins").text
        self.assertIn("CONFIRMED", confirmed_page)
        self.assertNotIn("Confirm exclusion", confirmed_page)
        self.assertEqual(self.client.patch(f"/api/allergies/{allergy['id']}", json={"is_active": False}, headers=headers).status_code, 200)
        self.assertNotIn("Sesame", self.client.get("/health-checkins").text)

    def test_web_core_parity_pages_require_and_render_account(self):
        for path in ("/meals", "/health-checkins", "/allergies", "/pantry"):
            self.assertEqual(self.client.get(path, follow_redirects=False).status_code, 307)

        self.client.cookies.set("user_session", "mock-token-webpages@example.com")
        for path, heading in (("/meals", "Meal Log"), ("/health-checkins", "Health &amp; Allergies Tracker"), ("/allergies", "Allergies"), ("/pantry", "Pantry")):
            response = self.client.get(path)
            self.assertEqual(response.status_code, 200, path)
            self.assertIn(heading, response.text)
        pantry_page = self.client.get("/pantry")
        self.assertIn("Add ingredient", pantry_page.text)
        self.assertIn("deletePantryItem", pantry_page.text)
        self.assertNotIn("Suggest recipes", pantry_page.text)
        self.assertNotIn("/api/recipes/suggest", pantry_page.text)

    def test_web_google_auth_cookie_expires_with_token(self):
        response = self.client.post(
            "/auth/google",
            json={"id_token": "mock-token-webuser@example.com"}
        )
        self.assertEqual(response.status_code, 200)
        self.assertIn('user_session="mock-token-webuser@example.com"', response.headers["set-cookie"])
        self.assertRegex(response.headers["set-cookie"].lower(), r"max-age=(?:359[0-9]|3600)")

    @patch("auth.id_token.verify_oauth2_token", return_value={"sub": "google-user"})
    def test_google_token_verification_allows_small_clock_skew(self, verify_token):
        idinfo = verify_google_id_token("signed-google-token")
        self.assertEqual(idinfo["sub"], "google-user")
        self.assertEqual(verify_token.call_args.kwargs["clock_skew_in_seconds"], 5)

    def test_grocery_limit_preference_round_trips_and_rejects_tiny_limits(self):
        headers = {"Authorization": "Bearer mock-token-grocerylimit@example.com"}
        saved = self.client.put("/api/user/preferences", json={"max_grocery_items": 30}, headers=headers)
        self.assertEqual(saved.status_code, 200, saved.text)
        self.assertEqual(self.client.get("/api/user/preferences", headers=headers).json()["max_grocery_items"], 30)
        self.assertEqual(
            self.client.put("/api/user/preferences", json={"max_grocery_items": 2}, headers=headers).status_code, 422)
        cleared = self.client.put("/api/user/preferences", json={"max_grocery_items": None}, headers=headers)
        self.assertIsNone(cleared.json()["max_grocery_items"])

    @staticmethod
    def fake_meals(bad_slots=(), bad_rounds=99):
        """Stand-in for _request_openai_structured that answers meal batches from the slots in the prompt."""
        import re
        import plan_generation as pg

        state = {"calls": [], "rejections": 0}

        def respond(system, prompt, model, max_completion_tokens):
            state["calls"].append(prompt)
            slots = json.loads(re.search(r"Slots \(day_of_week, meal_type\)[^:]*: (\[.*\])", prompt).group(1))
            meals = []
            for day, meal_type in slots:
                bad = (day, meal_type) in bad_slots and state["rejections"] < bad_rounds
                meals.append(pg._MealOut(
                    day_of_week=day, meal_type=meal_type, title=f"{meal_type.title()} {day}", description="d",
                    ingredients=[pg._Ingredient(name="Truffles" if bad else "Rice", quantity="1 cup")],
                    instructions=["Cook"], prep_time_minutes=5, cook_time_minutes=10, servings=1,
                    estimated_calories=400, estimated_sugar_grams=2, estimated_protein_grams=20,
                    estimated_carbs_grams=50, estimated_fat_grams=10, rationale="r",
                ))
            if len(state["calls"]) > 4:
                state["rejections"] += 1
            return pg._MealsResponse(summary="Planned", meals=meals)

        respond.state = state
        return respond

    def test_structured_output_schema_is_strict_and_keeps_title_fields(self):
        import plan_generation as pg

        schema = pg._strict_schema(pg._MealsResponse)

        def check(node):
            if isinstance(node, dict):
                if "properties" in node:
                    self.assertFalse(node["additionalProperties"])
                    self.assertEqual(node["required"], list(node["properties"]))
                for value in node.values():
                    check(value)
            elif isinstance(node, list):
                for value in node:
                    check(value)

        check(schema)
        self.assertIn("title", schema["$defs"]["_MealOut"]["properties"])

    @patch("plan_generation.load_openai_api_key", return_value="test-key")
    @patch("plan_generation.requests.post")
    def test_structured_request_sends_strict_json_schema(self, post, _key):
        import plan_generation as pg

        class Resp:
            def raise_for_status(self):
                return None

            def json(self):
                return {"choices": [{"message": {"content": json.dumps({
                    "summary": "s", "groceries": [{"name": "Rice", "quantity": "1 kg", "category": "Pantry"}],
                })}}]}

        post.return_value = Resp()
        result = pg._request_openai_structured("sys", "user", pg._BasketResponse, 100)
        self.assertEqual(result.groceries[0].name, "Rice")
        response_format = post.call_args.kwargs["json"]["response_format"]
        self.assertEqual(response_format["type"], "json_schema")
        self.assertTrue(response_format["json_schema"]["strict"])

    @patch("plan_generation._request_openai_structured")
    def test_basket_is_capped_deduplicated_and_skips_pantry_and_free_items(self, structured):
        import plan_generation as pg
        from schemas import PantryItemDto

        items = [("Eggs", "Dairy & Substitutes"), ("Egg", "Dairy & Substitutes"), ("Salt", "Pantry"),
             ("Olive oil", "Pantry"), ("Rice", "Pantry"), ("Lentils", "Staples"), ("Spinach", "Produce"),
                 ("Chicken", "Meats & Proteins"), ("Carrots", "Produce"), ("Peas", "Frozen")]
        structured.return_value = pg._BasketResponse(summary="Week", groceries=[
            pg._BasketItem(name=name, quantity="1", category=category) for name, category in items
        ])
        preferences = type("P", (), {
            "primary_goal": "Balanced", "native_cuisine": "Indian", "staple_foods": "", "typical_ingredients": "",
            "custom_notes": "", "daily_calories": 2200, "max_grocery_items": 4,
        })()
        summary, groceries = pg.generate_grocery_basket(
            preferences, "HISTORY-MARKER", [PantryItemDto(id=1, created_at=0, name="olive oil", quantity="1 bottle")])

        self.assertEqual([item.name for item in groceries], ["Eggs", "Rice", "Lentils", "Spinach", "Chicken", "Carrots"])
        prompt = structured.call_args.args[1]
        self.assertIn("limit of 4 distinct items", prompt)
        self.assertIn("items in those four categories are exempt", prompt)
        self.assertIn("spices, rice", prompt)
        self.assertIn("HISTORY-MARKER", prompt)
        self.assertIn("Indian", prompt)

    @patch("plan_generation.load_openai_api_key", return_value="test-key")
    @patch("plan_generation._request_openai_structured")
    def test_full_pantry_does_not_reduce_grocery_limit(self, structured, _key):
        import plan_generation as pg
        from schemas import PantryItemDto
        from types import SimpleNamespace

        preferences = SimpleNamespace(
            max_grocery_items=5, primary_goal="Balanced", native_cuisine="Indian", staple_foods="",
            typical_ingredients="", custom_notes="", daily_calories=2200,
        )
        pantry = [PantryItemDto(id=index, created_at=0, name=name, category=category) for index, (name, category) in enumerate([
            ("Rice", "Staples"), ("Ghee", "Oils & Fats"), ("Cumin", "Spices"),
            ("Salt", "Spices"), ("Olive oil", "Oils & Fats"), ("rice", "Staples"),
        ])]
        structured.return_value = pg._BasketResponse(summary="Week", groceries=[
            pg._BasketItem(name=name, quantity="1", category="Produce")
            for name in ("Tomatoes", "Carrots", "Onions", "Spinach", "Broccoli", "Peas")
        ])
        summary, groceries = pg.generate_grocery_basket(preferences, pantry_items=pantry)
        self.assertEqual(len(groceries), 5)
        self.assertEqual(summary, "Week")
        structured.assert_called_once()

    def test_inventory_budget_counts_pantry_and_unchecked_items_once(self):
        owner = {"Authorization": "Bearer mock-token-inventory-budget@example.com"}
        other = {"Authorization": "Bearer mock-token-inventory-other@example.com"}
        self.client.put("/api/user/preferences", json={"max_grocery_items": 5}, headers=owner)
        rice = self.client.post("/api/pantry", json={"name": "Rice", "quantity": "2 bags", "category": "Staples", "notes": "Basmati"}, headers=owner).json()
        self.client.post("/api/pantry", json={"name": "Cumin", "category": "Spices"}, headers=owner)
        self.client.post("/api/pantry", json={"name": "Other user's ingredient"}, headers=other)
        plan = self.client.post("/api/plans", json={"week_start_date": 1, "groceries": [
            {"name": "rice", "category": "Staples"}, {"name": "Ghee", "category": "Oils & Fats"},
            {"name": "Tomatoes", "category": "Produce"}, {"name": "Flour", "category": "Pantry"},
            {"name": "Cumin", "category": "Spices"},
        ]}, headers=owner).json()
        budget = self.client.get("/api/inventory/budget", headers=owner).json()
        self.assertEqual(budget, {"excluded_count": 4, "grocery_count": 1, "total_count": 5, "limit": 5, "remaining": 4})
        ghee = next(item for item in plan["groceries"] if item["name"] == "Ghee")
        self.assertEqual(self.client.post(f"/api/groceries/{ghee['id']}/purchase", json={"is_purchased": True}, headers=owner).status_code, 200)
        budget = self.client.get("/api/inventory/budget", headers=owner).json()
        self.assertEqual(budget, {"excluded_count": 3, "grocery_count": 1, "total_count": 4, "limit": 5, "remaining": 4})
        pantry = self.client.get("/api/pantry", headers=owner).json()
        self.assertEqual(next(item for item in pantry if item["name"] == "Ghee")["category"], "Oils & Fats")
        updated = self.client.patch(f"/api/pantry/{rice['id']}", json={"category": "Pantry"}, headers=owner).json()
        self.assertEqual((updated["quantity"], updated["notes"]), ("2 bags", "Basmati"))
        self.assertEqual(self.client.get("/api/inventory/budget").status_code, 401)
        other_budget = self.client.get("/api/inventory/budget", headers=other).json()
        self.assertEqual(other_budget["excluded_count"], 0)
        self.assertEqual((other_budget["limit"], other_budget["remaining"]), (30, 30))

    def test_full_pantry_generation_preserves_stock_and_reuses_list(self):
        import time
        import plan_generation as pg
        headers = {"Authorization": "Bearer mock-token-full-pantry@example.com"}
        self.client.put("/api/user/preferences", json={"max_grocery_items": 5}, headers=headers)
        for name, category in (("Rice", "Staples"), ("Cumin", "Spices"), ("Ghee", "Oils & Fats"),
                               ("Lentils", "Staples"), ("Salt", "Spices")):
            self.client.post("/api/pantry", json={"name": name, "category": category}, headers=headers)
        week_start = int(time.time() * 1000)
        with patch("plan_generation.load_openai_api_key", return_value="test-key"), patch("plan_generation._request_openai_structured") as model:
            model.return_value = pg._BasketResponse(summary="Week", groceries=[
                pg._BasketItem(name="Tomatoes", quantity="1", category="Produce")
            ])
            first = self.client.post("/api/plans/generate", json={"force_regenerate": True, "week_start_date": week_start}, headers=headers)
            again = self.client.post("/api/plans/generate", json={"week_start_date": week_start}, headers=headers)
        self.assertEqual(first.status_code, 200, first.text)
        self.assertEqual([item["name"] for item in first.json()["groceries"]], ["Tomatoes"])
        self.assertEqual(again.json()["id"], first.json()["id"])
        self.assertEqual(len(self.client.get("/api/pantry", headers=headers).json()), 5)
        model.assert_called_once()

    @patch("routers.api.generate_grocery_basket")
    def test_generate_builds_grocery_stage_and_reuses_current_week(self, basket):
        from schemas import GroceryItemDto

        basket.return_value = ("Lean week", [
            GroceryItemDto(name="Rice", quantity="1 kg", category="Pantry"),
            GroceryItemDto(name="Spinach", quantity="2 bags", category="Produce"),
        ])
        headers = {"Authorization": "Bearer mock-token-basketstage@example.com"}
        first = self.client.post("/api/plans/generate", json={"force_regenerate": True}, headers=headers)
        self.assertEqual(first.status_code, 200, first.text)
        self.assertEqual(first.json()["stage"], "GROCERIES")
        self.assertEqual(first.json()["meals"], [])
        self.assertEqual([g["name"] for g in first.json()["groceries"]], ["Rice", "Spinach"])

        again = self.client.post("/api/plans/generate", json={}, headers=headers)
        self.assertEqual(again.json()["id"], first.json()["id"])
        self.assertEqual(basket.call_count, 1)
        self.assertEqual(self.client.get("/api/plans/current", headers=headers).json()["stage"], "GROCERIES")

    @patch("routers.api.generate_grocery_basket")
    def test_new_week_builds_a_new_grocery_list(self, basket):
        import time
        from schemas import GroceryItemDto

        day_ms = 86400000
        now_ms = int(time.time() * 1000)
        this_week = now_ms - (now_ms % day_ms)
        basket.return_value = ("s", [GroceryItemDto(name="Rice", quantity="1", category="Pantry")])
        headers = {"Authorization": "Bearer mock-token-weekuser@example.com"}

        old = self.client.post("/api/plans/generate", json={"week_start_date": this_week - 7 * day_ms}, headers=headers)
        new = self.client.post("/api/plans/generate", json={"week_start_date": this_week}, headers=headers)
        self.assertNotEqual(old.json()["id"], new.json()["id"])
        self.assertEqual(new.json()["week_start_date"], this_week)
        self.assertEqual(basket.call_count, 2)
        self.assertEqual(self.client.post(
            "/api/plans/generate", json={"week_start_date": this_week - 60 * day_ms}, headers=headers).status_code, 422)

    @patch("routers.api.plan_meals_from_groceries")
    @patch("routers.api.generate_grocery_basket")
    def test_planning_meals_uses_the_edited_grocery_list(self, basket, plan_meals):
        from schemas import GroceryItemDto, PlannedMealDto

        basket.return_value = ("s", [
            GroceryItemDto(name="Rice", quantity="1 kg", category="Pantry"),
            GroceryItemDto(name="Spinach", quantity="2 bags", category="Produce"),
        ])
        plan_meals.return_value = ("Planned from list", [
            PlannedMealDto(day_of_week=d, meal_type=t, title=f"{t} {d}", ingredients=["1 cup Rice"], instructions=["Cook"])
            for d in range(7) for t in ("BREAKFAST", "LUNCH", "DINNER")
        ])
        headers = {"Authorization": "Bearer mock-token-editlist@example.com"}
        plan = self.client.post("/api/plans/generate", json={"force_regenerate": True}, headers=headers).json()
        spinach = next(g for g in plan["groceries"] if g["name"] == "Spinach")
        self.assertEqual(self.client.delete(f"/api/groceries/{spinach['id']}", headers=headers).status_code, 200)
        self.client.post("/api/plans/current/groceries", json={"name": "Lentils", "quantity": "1 bag", "category": "Pantry"}, headers=headers)

        planned = self.client.post("/api/plans/current/plan-meals", headers=headers)
        self.assertEqual(planned.status_code, 200, planned.text)
        self.assertEqual(planned.json()["stage"], "PLANNED")
        self.assertEqual(len(planned.json()["meals"]), 21)
        self.assertEqual(planned.json()["summary"], "Planned from list")
        self.assertEqual(sorted(g["name"] for g in planned.json()["groceries"]), ["Lentils", "Rice"])
        used = [item.name for item in plan_meals.call_args.args[1]]
        self.assertEqual(sorted(used), ["Lentils", "Rice"])

    def test_grocery_item_can_be_removed_by_name_and_category(self):
        headers = {"Authorization": "Bearer mock-token-removeitem@example.com"}
        self.client.post("/api/plans", json={
            "week_start_date": 1700000000000, "summary": "List", "stage": "GROCERIES", "meals": [],
            "groceries": [{"name": "Rice", "quantity": "1", "category": "Pantry"},
                          {"name": "Kale", "quantity": "1", "category": "Produce"}],
        }, headers=headers)
        removed = self.client.post(
            "/api/plans/current/groceries/remove", json={"name": "Kale", "category": "Produce"}, headers=headers)
        self.assertEqual(removed.status_code, 200, removed.text)
        names = [g["name"] for g in self.client.get("/api/plans/current", headers=headers).json()["groceries"]]
        self.assertEqual(names, ["Rice"])
        missing = self.client.post(
            "/api/plans/current/groceries/remove", json={"name": "Kale", "category": "Produce"}, headers=headers)
        self.assertEqual(missing.status_code, 404)

    def test_planning_meals_requires_a_plan_with_groceries(self):
        headers = {"Authorization": "Bearer mock-token-nolist@example.com"}
        self.assertEqual(self.client.post("/api/plans/current/plan-meals", headers=headers).status_code, 404)
        self.client.post("/api/plans", json={
            "week_start_date": 1700000000000, "summary": "Empty", "stage": "GROCERIES", "meals": [], "groceries": [],
        }, headers=headers)
        self.assertEqual(self.client.post("/api/plans/current/plan-meals", headers=headers).status_code, 400)

    @patch("plan_generation.load_openai_api_key", return_value="test-key")
    @patch("plan_generation._request_openai_structured")
    def test_meals_only_use_list_items_with_retry_and_repeat_fallback(self, structured, _key):
        import plan_generation as pg
        from schemas import GroceryItemDto

        preferences = type("P", (), {
            "primary_goal": "Balanced", "native_cuisine": "", "staple_foods": "", "typical_ingredients": "",
            "custom_notes": "", "daily_calories": 2200,
        })()
        groceries = [GroceryItemDto(name="Rice", quantity="2 kg", category="Pantry")]

        structured.side_effect = self.fake_meals(bad_slots={(4, "LUNCH")}, bad_rounds=1)
        _, meals = pg.plan_meals_from_groceries(preferences, groceries, "")
        self.assertEqual(len(meals), 21)
        self.assertTrue(all("Truffles" not in " ".join(m.ingredients) for m in meals))
        self.assertIn("Truffles", structured.side_effect.state["calls"][-1])

        structured.side_effect = self.fake_meals(bad_slots={(4, "LUNCH")})
        _, meals = pg.plan_meals_from_groceries(preferences, groceries, "")
        lunch = next(m for m in meals if (m.day_of_week, m.meal_type) == (4, "LUNCH"))
        self.assertEqual(lunch.ingredients, ["1 cup Rice"])
        self.assertTrue(all("Truffles" not in " ".join(m.ingredients) for m in meals))

    @patch("plan_generation.load_openai_api_key", return_value="test-key")
    @patch("plan_generation._request_openai_structured")
    def test_grocery_basket_prompt_includes_eaten_meals_feedback_and_allergies(self, structured, _key):
        import plan_generation as pg

        structured.return_value = pg._BasketResponse(summary="s", groceries=[
            pg._BasketItem(name="Rice", quantity="1 kg", category="Pantry")])
        headers = {"Authorization": "Bearer mock-token-memory@example.com"}
        self.client.post("/api/plans", json={
            "week_start_date": 1700000000000,
            "summary": "Seed plan",
            "meals": [{"day_of_week": 1, "meal_type": "DINNER", "title": "Zesty Chickpea Curry",
                       "ingredients": ["chickpeas"]}],
            "groceries": [],
        }, headers=headers)
        done = self.client.put(
            "/api/plans/current/meals/1/dinner/complete",
            json={"is_completed": True, "adjustment_feedback": "Needed less chili"},
            headers=headers,
        )
        self.assertEqual(done.status_code, 200, done.text)
        self.client.post("/api/allergies", json={"allergen": "Sesame", "severity": "CONFIRMED"}, headers=headers)

        response = self.client.post("/api/plans/generate", json={"force_regenerate": True}, headers=headers)
        self.assertEqual(response.status_code, 200, response.text)
        prompt = structured.call_args.args[1]
        self.assertIn("Zesty Chickpea Curry", prompt)
        self.assertIn("Needed less chili", prompt)
        self.assertIn("Sesame", prompt)

    def test_meal_health_and_allergy_records_are_user_scoped(self):
        owner_headers = {"Authorization": "Bearer mock-token-recordowner@example.com"}
        other_headers = {"Authorization": "Bearer mock-token-otheruser@example.com"}

        meal_response = self.client.post("/api/meal-logs", json={
            "title": "Test lunch",
            "source": "COOKED",
            "ingredients": ["rice"],
        }, headers=owner_headers)
        self.assertEqual(meal_response.status_code, 201, meal_response.text)
        self.assertEqual(self.client.get("/api/meal-logs", headers=owner_headers).json()[0]["title"], "Test lunch")

        health_response = self.client.post("/api/health-logs", json={
            "meal_log_id": meal_response.json()["id"],
            "digestion_status": "Bloated",
            "symptoms": ["Bloating"],
        }, headers=owner_headers)
        self.assertEqual(health_response.status_code, 201, health_response.text)
        self.assertEqual(self.client.get("/api/health-logs", headers=owner_headers).json()[0]["symptoms"], ["Bloating"])

        allergy_response = self.client.post("/api/allergies", json={
            "allergen": "Peanuts",
            "severity": "CONFIRMED",
        }, headers=owner_headers)
        self.assertEqual(allergy_response.status_code, 201, allergy_response.text)
        foreign_update = self.client.patch(
            f"/api/allergies/{allergy_response.json()['id']}",
            json={"is_active": False},
            headers=other_headers,
        )
        self.assertEqual(foreign_update.status_code, 404)

    def test_protected_api_rejects_missing_credentials(self):
        self.assertEqual(self.client.get("/api/plans/current").status_code, 401)
        self.assertEqual(self.client.post("/api/plans/generate", json={}).status_code, 401)

    @patch("routers.api.search_places")
    def test_eating_out_requires_saved_search_area(self, search):
        headers = {"Authorization": "Bearer mock-token-noarea@example.com"}
        self.client.post("/api/plans", json={
            "week_start_date": 1700000000000,
            "summary": "No area plan",
            "meals": [{"day_of_week": 0, "meal_type": "LUNCH", "title": "Soup"}],
            "groceries": [],
        }, headers=headers)
        response = self.client.post("/api/plans/current/meals/0/lunch/eating-out", json={}, headers=headers)
        self.assertEqual(response.status_code, 400)
        search.assert_not_called()

    @patch("eating_out.os.getenv", return_value="")
    def test_development_places_configuration_explains_local_key_requirement(self, getenv):
        from eating_out import PlacesSearchError, load_places_api_key
        with patch("eating_out.settings.ENV", "development"), patch(
            "eating_out.settings.GOOGLE_PLACES_SECRET_VERSION",
            "projects/test/secrets/places/versions/latest",
        ):
            with self.assertRaisesRegex(PlacesSearchError, "Set GOOGLE_PLACES_API_KEY"):
                load_places_api_key()

    @patch("eating_out.load_places_api_key", return_value="test-secret")
    @patch("eating_out.requests.post")
    def test_places_search_uses_text_area_and_only_requests_needed_fields(self, post, _key):
        from eating_out import PLACES_FIELD_MASK, search_places

        class FakePlacesResponse:
            def raise_for_status(self):
                return None

            def json(self):
                return {"places": [{
                    "id": "place-123",
                    "displayName": {"text": "Example Grill"},
                    "formattedAddress": "1 Main St, Seattle, WA",
                    "primaryTypeDisplayName": {"text": "Grill"},
                    "googleMapsUri": "https://maps.google.com/example",
                    "priceLevel": "PRICE_LEVEL_MODERATE",
                }]}

        post.return_value = FakePlacesResponse()
        venues = search_places("Salmon bowl", "Salmon with greens", "Seattle, WA", 4)
        self.assertEqual(venues[0]["id"], "place-123")
        self.assertEqual(post.call_args.args[0], "https://places.googleapis.com/v1/places:searchText")
        self.assertIn("places.googleMapsUri", PLACES_FIELD_MASK)
        self.assertNotIn("locationBias", post.call_args.kwargs["json"])
        self.assertNotIn("latitude", post.call_args.kwargs["json"])
        self.assertEqual(post.call_args.kwargs["headers"]["X-Goog-Api-Key"], "test-secret")
        self.assertNotIn("test-secret", json.dumps(post.call_args.kwargs["json"]))

    @patch("eating_out._request_openai_json")
    def test_eating_out_order_ideas_keep_place_price_and_unverified_notice(self, request_json):
        from eating_out import make_order_ideas
        from models import UserPreference

        request_json.return_value = {"suggestions": [{
            "place_id": "place-123",
            "order_idea": "Ask whether grilled salmon is available.",
            "rationale": "Similar flavor profile to the planned meal.",
        }]}
        place = {
            "id": "place-123",
            "displayName": {"text": "Example Grill"},
            "formattedAddress": "1 Main St, Seattle, WA",
            "primaryTypeDisplayName": {"text": "Grill"},
            "googleMapsUri": "https://maps.google.com/example",
            "priceLevel": "PRICE_LEVEL_MODERATE",
        }
        meal = type("PlannedMeal", (), {"title": "Salmon bowl", "description": "Salmon and greens"})()
        preferences = UserPreference(primary_goal="Balanced", native_cuisine="Pacific Northwest")
        venue = make_order_ideas(meal, preferences, ["Sesame"], [place])[0]
        self.assertEqual(venue.price_level, "Moderate")
        self.assertEqual(venue.google_maps_url, place["googleMapsUri"])
        self.assertIn("not verified", venue.order_idea_notice)
        self.assertIn("Sesame", request_json.call_args.args[1])

    @patch("routers.api.make_order_ideas")
    @patch("routers.api.search_places")
    def test_eating_out_suggestions_use_saved_area_and_do_not_change_plan(self, search, make_ideas):
        headers = {"Authorization": "Bearer mock-token-eatingout@example.com"}
        pref = self.client.put("/api/user/preferences", json={"venue_search_area": "Seattle, WA"}, headers=headers)
        self.assertEqual(pref.status_code, 200)
        self.assertEqual(self.client.get("/api/user/preferences", headers=headers).json()["venue_search_area"], "Seattle, WA")

        saved = self.client.post("/api/plans", json={
            "week_start_date": 1700000000000,
            "summary": "Meal remains original",
            "meals": [{
                "day_of_week": 1,
                "meal_type": "DINNER",
                "title": "Salmon rice bowl",
                "description": "Salmon with greens and rice",
                "ingredients": ["salmon", "rice"],
                "instructions": ["Cook salmon"],
            }],
            "groceries": [],
        }, headers=headers)
        meal_id = saved.json()["meals"][0]["id"]
        search.return_value = [{"id": "place-1", "displayName": {"text": "Harbor Kitchen"}}]
        from schemas import EatingOutVenueDto
        make_ideas.return_value = [EatingOutVenueDto(
            place_id="place-1", name="Harbor Kitchen", address="Seattle, WA",
            order_idea="Look for a grilled salmon bowl; menu availability is unverified.",
        )]

        response = self.client.post(
            "/api/plans/current/meals/1/dinner/eating-out",
            json={"limit": 3},
            headers=headers,
        )
        self.assertEqual(response.status_code, 200, response.text)
        self.assertEqual(response.json()["search_area"], "Seattle, WA")
        self.assertEqual(response.json()["venues"][0]["place_id"], "place-1")
        self.assertIn("unverified", response.json()["venues"][0]["order_idea"])
        search.assert_called_once_with("Salmon rice bowl", "Salmon with greens and rice", "Seattle, WA", 3)
        self.assertEqual(make_ideas.call_args.args[2], [])
        current = self.client.get("/api/plans/current", headers=headers).json()
        self.assertEqual(current["meals"][0]["id"], meal_id)
        self.assertEqual(current["meals"][0]["title"], "Salmon rice bowl")

    @patch("routers.api.customize_meal")
    def test_authenticated_meal_customization_persists(self, customize):
        headers = {"Authorization": "Bearer mock-token-custommeal@example.com"}
        saved = self.client.post("/api/plans", json={
            "week_start_date": 1700000000000,
            "summary": "Existing plan",
            "meals": [{
                "day_of_week": 0,
                "meal_type": "DINNER",
                "title": "Bean Bowl",
                "description": "A simple bowl",
                "ingredients": ["beans"],
                "instructions": ["Cook beans"],
            }],
            "groceries": [],
        }, headers=headers)
        self.assertEqual(saved.status_code, 200, saved.text)

        customize.return_value = {
            "title": "Spiced Bean Bowl",
            "description": "A brighter bowl",
            "ingredients": ["beans", "lime"],
            "instructions": ["Warm beans", "Finish with lime"],
            "prep_time_minutes": 5,
            "cook_time_minutes": 10,
            "servings": 1,
            "estimated_calories": 350,
            "rationale": "Adds acidity",
        }
        response = self.client.post(
            "/api/plans/current/meals/0/dinner/customize",
            json={"feedback": "Add more brightness"},
            headers=headers,
        )
        self.assertEqual(response.status_code, 200, response.text)
        self.assertEqual(response.json()["title"], "Spiced Bean Bowl")
        self.assertEqual(response.json()["adjustment_feedback"], "Updated to: Add more brightness")
        customize.assert_called_once()

    def test_web_grocery_page_without_a_plan_offers_to_generate_the_list(self):
        token = "mock-token-firstlist@example.com"
        self.client.cookies.set("user_session", token)
        page = self.client.get("/groceries").text
        self.assertIn("Generate grocery list", page)
        self.assertIn("generateGroceryList", page)

    def test_food_persona_page_contains_profile_inputs_and_feedback(self):
        token = "mock-token-foodpersona@example.com"
        headers = {"Authorization": f"Bearer {token}"}
        saved = self.client.put("/api/user/preferences", json={
            "native_cuisine": "Indian", "staple_foods": "Rice", "max_grocery_items": 20,
        }, headers=headers)
        self.assertEqual(saved.status_code, 200, saved.text)
        self.client.cookies.set("user_session", token)

        page = self.client.get("/food-persona")
        self.assertEqual(page.status_code, 200)
        for expected in ("Food Persona", "Your food persona", 'id="persona-summary"', 'id="persona-feedback-form"'):
            self.assertIn(expected, page.text)
        for removed in ("Your food details", "Save Food Details", 'id="preferences-form"',
                        'id="native_cuisine"', 'id="max_grocery_items"'):
            self.assertNotIn(removed, page.text)
        self.assertNotIn("Save Preferences", page.text)
        self.assertEqual(self.client.get("/preferences").status_code, 200)

    def test_web_grocery_stage_shows_list_and_budget(self):
        token = "mock-token-webstage@example.com"
        headers = {"Authorization": f"Bearer {token}"}
        self.client.put("/api/user/preferences", json={"max_grocery_items": 5}, headers=headers)
        self.client.post("/api/plans", json={
            "week_start_date": 1700000000000, "summary": "Basket", "stage": "GROCERIES", "meals": [],
            "groceries": [{"name": f"Item{i}", "quantity": "1", "category": "Produce"} for i in range(6)],
        }, headers=headers)
        self.client.cookies.set("user_session", token)

        groceries = self.client.get("/groceries").text
        self.assertIn("Item0", groceries)
        self.assertIn("Item5", groceries)
        self.assertIn("Regenerate list", groceries)
        self.assertIn("limit 5", groceries)
        self.assertIn("over your limit of 5", groceries)
        self.assertIn("/purchase", groceries)

    def test_dashboard_offers_pantry_based_meal_ideas(self):
        token = "mock-token-ideaspage@example.com"
        self.client.post("/api/plans", json={
            "week_start_date": 1700000000000,
            "meals": [{"day_of_week": 0, "meal_type": "DINNER", "title": "Old Planned Dinner"}],
            "groceries": [],
        }, headers={"Authorization": f"Bearer {token}"})
        self.client.cookies.set("user_session", token)
        response = self.client.get("/dashboard")
        self.assertEqual(response.status_code, 200)
        for expected in ('id="idea-form"', 'value="BREAKFAST"', 'value="LUNCH"', 'value="DINNER"',
                         "'/api/meal-ideas'", 'href="/pantry"', 'href="/groceries"'):
            self.assertIn(expected, response.text)
        self.assertNotIn("Old Planned Dinner", response.text)

    def test_dashboard_exposes_explicit_meal_idea_logging(self):
        token = "mock-token-pastlock@example.com"
        saved = self.client.post("/api/plans", json={
            "week_start_date": 1700000000000,
            "summary": "Lock test",
            "meals": [{"day_of_week": 0, "meal_type": "LUNCH", "title": "Soup"}],
            "groceries": [],
        }, headers={"Authorization": f"Bearer {token}"})
        self.assertEqual(saved.status_code, 200, saved.text)
        self.client.cookies.set("user_session", token)
        page = self.client.get("/dashboard")
        self.assertEqual(page.status_code, 200)
        self.assertIn('id="idea-log-form"', page.text)
        self.assertIn("'/api/meal-logs'", page.text)
        self.assertNotIn("PLAN_WEEK_START", page.text)

    def test_checking_meal_by_id_adds_and_unchecking_removes_meal_log(self):
        headers = {"Authorization": "Bearer mock-token-weblog@example.com"}
        saved = self.client.post("/api/plans", json={
            "week_start_date": 1700000000000,
            "summary": "Web log plan",
            "meals": [{"day_of_week": 0, "meal_type": "DINNER", "title": "Veggie Stir Fry"}],
            "groceries": [],
        }, headers=headers)
        meal_id = saved.json()["meals"][0]["id"]

        checked = self.client.put(f"/api/meals/{meal_id}/complete", json={"is_completed": True}, headers=headers)
        self.assertEqual(checked.status_code, 200, checked.text)
        titles = [log["title"] for log in self.client.get("/api/meal-logs", headers=headers).json()]
        self.assertEqual(titles, ["Veggie Stir Fry"])
        self.assertEqual(self.client.get("/api/meal-logs", headers=headers).json()[0]["meal_type"], "DINNER")

        self.client.put(f"/api/meals/{meal_id}/complete", json={"is_completed": False}, headers=headers)
        self.assertEqual(self.client.get("/api/meal-logs", headers=headers).json(), [])

    def test_previously_completed_meals_are_backfilled_into_meal_log(self):
        headers = {"Authorization": "Bearer mock-token-backfill@example.com"}
        self.client.post("/api/plans", json={
            "week_start_date": 1700000000000,
            "summary": "Backfill plan",
            "meals": [{"day_of_week": 0, "meal_type": "LUNCH", "title": "Old Checked Soup", "is_completed": True}],
            "groceries": [],
        }, headers=headers)
        logs = self.client.get("/api/meal-logs", headers=headers).json()
        self.assertEqual([log["title"] for log in logs], ["Old Checked Soup"])
        self.assertEqual(logs[0]["meal_type"], "LUNCH")
        self.assertEqual(len(self.client.get("/api/meal-logs", headers=headers).json()), 1)

    def test_api_router_does_not_shadow_ai_helpers(self):
        import plan_generation
        import routers.api as api_module
        self.assertIs(api_module.customize_meal, plan_generation.customize_meal)
        self.assertIs(api_module.analyze_allergy_feedback, plan_generation.analyze_allergy_feedback)

    @patch("routers.api.analyze_allergy_feedback")
    def test_allergy_analysis_persists_suspected_items_for_owner(self, analyze):
        headers = {"Authorization": "Bearer mock-token-allergyowner@example.com"}
        other_headers = {"Authorization": "Bearer mock-token-allergyother@example.com"}
        analyze.return_value = [{
            "allergen": "Lactose",
            "severity": "SUSPECTED",
            "detected_reason": "Symptoms reported after dairy meals",
        }]
        response = self.client.post("/api/allergies/analyze", json={
            "events": [{
                "meal_title": "Creamy pasta",
                "ingredients": ["milk", "pasta"],
                "symptoms": ["Bloating"],
                "digestion_status": "Bloated",
            }]
        }, headers=headers)
        self.assertEqual(response.status_code, 200, response.text)
        self.assertEqual(response.json()[0]["severity"], "SUSPECTED")
        owner_allergies = self.client.get("/api/allergies", headers=headers).json()
        other_allergies = self.client.get("/api/allergies", headers=other_headers).json()
        self.assertEqual([item["allergen"] for item in owner_allergies], ["Lactose"])
        self.assertEqual(other_allergies, [])
        analyze.assert_called_once()

    def test_planned_meal_completion_creates_single_meal_log(self):
        headers = {"Authorization": "Bearer mock-token-completion@example.com"}
        saved = self.client.post("/api/plans", json={
            "week_start_date": 1700000000000,
            "summary": "Completion test plan",
            "meals": [{
                "day_of_week": 2,
                "meal_type": "LUNCH",
                "title": "Lentil soup",
                "description": "Simple soup",
                "ingredients": ["lentils"],
                "instructions": ["Simmer"],
                "estimated_calories": 400,
            }],
            "groceries": [],
        }, headers=headers)
        self.assertEqual(saved.status_code, 200, saved.text)

        path = "/api/plans/current/meals/2/lunch/complete"
        payload = {"is_completed": True, "adjustment_feedback": "Less salt"}
        self.assertEqual(self.client.put(path, json=payload, headers=headers).status_code, 200)
        self.assertEqual(self.client.put(path, json=payload, headers=headers).status_code, 200)
        logs = self.client.get("/api/meal-logs", headers=headers).json()
        self.assertEqual(len(logs), 1)
        self.assertEqual(logs[0]["title"], "Lentil soup")

        foreign = self.client.put(
            path,
            json={"is_completed": False},
            headers={"Authorization": "Bearer mock-token-foreign@example.com"},
        )
        self.assertEqual(foreign.status_code, 404)

    def test_grocery_state_and_custom_items_are_persistent_and_scoped(self):
        headers = {"Authorization": "Bearer mock-token-groceryowner@example.com"}
        other_headers = {"Authorization": "Bearer mock-token-groceryother@example.com"}
        saved = self.client.post("/api/plans", json={
            "week_start_date": 1700000000000,
            "summary": "Grocery test plan",
            "meals": [],
            "groceries": [{"name": "Rice", "quantity": "2 kg", "category": "Pantry"}],
        }, headers=headers)
        self.assertEqual(saved.status_code, 200, saved.text)

        updated = self.client.patch("/api/plans/current/groceries", json={
            "name": "Rice",
            "category": "Pantry",
            "is_purchased": True,
        }, headers=headers)
        self.assertEqual(updated.status_code, 200, updated.text)
        self.assertTrue(updated.json()["is_purchased"])

        created = self.client.post("/api/plans/current/groceries", json={
            "name": "Limes",
            "quantity": "4",
            "category": "Produce",
        }, headers=headers)
        self.assertEqual(created.status_code, 200, created.text)
        self.assertEqual(created.json()["name"], "Limes")

        foreign = self.client.patch("/api/plans/current/groceries", json={
            "name": "Rice",
            "category": "Pantry",
            "is_purchased": False,
        }, headers=other_headers)
        self.assertEqual(foreign.status_code, 404)

    def test_pantry_crud_is_scoped_to_account(self):
        headers = {"Authorization": "Bearer mock-token-pantryowner@example.com"}
        other_headers = {"Authorization": "Bearer mock-token-pantryother@example.com"}
        created = self.client.post("/api/pantry", json={
            "name": "Chickpeas", "quantity": "2 cans", "category": "Pantry", "notes": "low sodium"
        }, headers=headers)
        self.assertEqual(created.status_code, 201, created.text)
        item_id = created.json()["id"]
        self.assertEqual([item["name"] for item in self.client.get("/api/pantry", headers=headers).json()], ["Chickpeas"])
        self.assertEqual(self.client.get("/api/pantry", headers=other_headers).json(), [])

        updated = self.client.patch(f"/api/pantry/{item_id}", json={"quantity": "3 cans"}, headers=headers)
        self.assertEqual(updated.status_code, 200)
        self.assertEqual(updated.json()["quantity"], "3 cans")
        self.assertEqual(self.client.delete(f"/api/pantry/{item_id}", headers=other_headers).status_code, 404)
        self.assertEqual(self.client.delete(f"/api/pantry/{item_id}", headers=headers).status_code, 200)

    @patch("routers.api.suggest_recipes")
    def test_recipe_suggestions_use_pantry_and_return_additional_items(self, suggest):
        headers = {"Authorization": "Bearer mock-token-recipe@example.com"}
        self.client.post("/api/pantry", json={"name": "Chickpeas", "quantity": "2 cans"}, headers=headers)
        self.client.post("/api/allergies", json={"allergen": "Sesame", "is_active": True}, headers=headers)
        from schemas import RecipeIngredientDto, RecipeSuggestionDto
        suggest.return_value = [RecipeSuggestionDto(
            title="Chickpea Bowl",
            description="A quick pantry meal",
            ingredients_available=[RecipeIngredientDto(name="Chickpeas", quantity="1 can")],
            ingredients_to_get=[RecipeIngredientDto(name="Lemon", quantity="1")],
            instructions=["Rinse and warm the chickpeas."],
        )]

        response = self.client.post("/api/recipes/suggest", json={
            "count": 3,
            "max_additional_ingredients": 2,
        }, headers=headers)
        self.assertEqual(response.status_code, 200, response.text)
        recipe = response.json()["recipes"][0]
        self.assertEqual(recipe["ingredients_available"][0]["name"], "Chickpeas")
        self.assertEqual(recipe["ingredients_to_get"][0]["name"], "Lemon")
        args = suggest.call_args.args
        self.assertEqual(args[2], ["Sesame"])
        self.assertEqual(args[3].max_additional_ingredients, 2)

    def test_recipe_suggestions_require_pantry_inventory(self):
        response = self.client.post(
            "/api/recipes/suggest",
            json={},
            headers={"Authorization": "Bearer mock-token-empty-pantry@example.com"},
        )
        self.assertEqual(response.status_code, 400)

    def test_meal_log_cannot_link_another_users_record(self):
        owner_headers = {"Authorization": "Bearer mock-token-mealowner@example.com"}
        other_headers = {"Authorization": "Bearer mock-token-mealother@example.com"}
        meal = self.client.post("/api/meal-logs", json={"title": "Owner meal"}, headers=owner_headers)
        self.assertEqual(meal.status_code, 201)
        response = self.client.post("/api/health-logs", json={
            "meal_log_id": meal.json()["id"],
            "digestion_status": "Normal",
        }, headers=other_headers)
        self.assertEqual(response.status_code, 404)

    def test_auth_verify_and_preferences(self):
        mock_token = "mock-token-testuser@example.com"
        verify_resp = self.client.post("/api/auth/verify", json={"id_token": mock_token})
        self.assertEqual(verify_resp.status_code, 200)
        user_data = verify_resp.json()
        self.assertEqual(user_data["email"], "testuser@example.com")

        # Test preferences GET
        headers = {"Authorization": f"Bearer {mock_token}"}
        pref_resp = self.client.get("/api/user/preferences", headers=headers)
        self.assertEqual(pref_resp.status_code, 200)
        self.assertEqual(pref_resp.json()["primary_goal"], "Low Sugar Diet")

        # Test preferences PUT
        put_payload = {
            "primary_goal": "Gain Weight",
            "native_cuisine": "Mediterranean",
            "staple_foods": "Olive oil, Sourdough",
            "breakfast_preferences": "Eggs and Avocado",
            "typical_ingredients": "Garlic, Herbs",
            "preferred_recipe_sources": "allrecipes.com",
            "custom_notes": "High calorie",
            "daily_calories": 2800,
            "venue_search_area": "Seattle, WA"
        }
        put_resp = self.client.put("/api/user/preferences", json=put_payload, headers=headers)
        self.assertEqual(put_resp.status_code, 200)
        self.assertEqual(put_resp.json()["primary_goal"], "Gain Weight")
        self.assertEqual(put_resp.json()["preferred_recipe_sources"], "allrecipes.com")
        fetched_preferences = self.client.get("/api/user/preferences", headers=headers)
        self.assertEqual(fetched_preferences.json()["venue_search_area"], "Seattle, WA")

    def test_weekly_plan_persistence(self):
        mock_token = "mock-token-chef@example.com"
        headers = {"Authorization": f"Bearer {mock_token}"}

        plan_payload = {
            "week_start_date": 1700000000000,
            "summary": "Mediterranean Muscle Plan",
            "is_active": True,
            "meals": [
                {
                    "day_of_week": 0,
                    "meal_type": "BREAKFAST",
                    "title": "Avocado & Egg Toast",
                    "description": "Whole grain toast with avocado and fried eggs",
                    "ingredients": ["2 eggs", "1 avocado", "2 slices bread"],
                    "instructions": ["Toast bread", "Cook eggs", "Assemble"],
                    "prep_time_minutes": 5,
                    "cook_time_minutes": 5,
                    "servings": 1,
                    "estimated_calories": 450,
                    "estimated_protein_grams": 22.0,
                    "estimated_carbs_grams": 28.0,
                    "estimated_fat_grams": 26.0,
                    "estimated_sugar_grams": 2.0,
                    "rationale": "High healthy fats and complex carbs"
                }
            ],
            "groceries": [
                {
                    "name": "Eggs",
                    "quantity": "1 dozen",
                    "category": "Dairy & Substitutes",
                    "is_purchased": False
                }
            ]
        }

        save_resp = self.client.post("/api/plans", json=plan_payload, headers=headers)
        self.assertEqual(save_resp.status_code, 200)
        saved_data = save_resp.json()
        self.assertEqual(saved_data["summary"], "Mediterranean Muscle Plan")
        self.assertEqual(len(saved_data["meals"]), 1)
        self.assertEqual(saved_data["meals"][0]["title"], "Avocado & Egg Toast")

        # Fetch current plan
        fetch_resp = self.client.get("/api/plans/current", headers=headers)
        self.assertEqual(fetch_resp.status_code, 200)
        fetched_data = fetch_resp.json()
        self.assertEqual(fetched_data["summary"], "Mediterranean Muscle Plan")
        self.assertEqual(len(fetched_data["groceries"]), 1)
        self.assertEqual(fetched_data["groceries"][0]["name"], "Eggs")

    @patch("plan_generation.load_openai_api_key", return_value="test-key")
    @patch("plan_generation._request_openai_structured")
    def test_regenerating_grocery_list_preserves_manual_items_and_respects_budget(self, structured, _key):
        import time
        import plan_generation as pg

        headers = {"Authorization": "Bearer mock-token-manualpreserve@example.com"}
        self.client.put("/api/user/preferences", json={"max_grocery_items": 5}, headers=headers)
        week_start = int(time.time() * 1000)

        # First generation creates AI items (is_manual=False)
        structured.return_value = pg._BasketResponse(summary="Initial week", groceries=[
            pg._BasketItem(name="Spinach", quantity="2 bags", category="Produce"),
            pg._BasketItem(name="Chicken", quantity="2 lb", category="Meats & Proteins"),
        ])
        first = self.client.post(
            "/api/plans/generate",
            json={"force_regenerate": True, "week_start_date": week_start},
            headers=headers,
        )
        self.assertEqual(first.status_code, 200, first.text)
        self.assertTrue(all(not g["is_manual"] for g in first.json()["groceries"]))

        # Add manual items: one unchecked, one checked off
        added_avocados = self.client.post(
            "/api/plans/current/groceries",
            json={"name": "Avocados", "quantity": "4", "category": "Produce"},
            headers=headers,
        ).json()
        self.assertTrue(added_avocados["is_manual"])

        added_coffee = self.client.post(
            "/api/plans/current/groceries",
            json={"name": "Coffee Beans", "quantity": "1 bag", "category": "Snacks/Other"},
            headers=headers,
        ).json()
        self.assertEqual(
            self.client.post(
                f"/api/groceries/{added_coffee['id']}/purchase",
                json={"is_purchased": True},
                headers=headers,
            ).status_code,
            200,
        )

        # Regenerate: AI returns duplicate "Avocado" plus 6 other counted items (limit is 5 total counted)
        structured.return_value = pg._BasketResponse(summary="Regenerated week", groceries=[
            pg._BasketItem(name="Avocado", quantity="1", category="Produce"),
            pg._BasketItem(name="Broccoli", quantity="2 heads", category="Produce"),
            pg._BasketItem(name="Salmon", quantity="1.5 lb", category="Meats & Proteins"),
            pg._BasketItem(name="Eggs", quantity="1 dozen", category="Dairy & Substitutes"),
            pg._BasketItem(name="Blueberries", quantity="1 pint", category="Produce"),
            pg._BasketItem(name="Carrots", quantity="1 bag", category="Produce"),
        ])
        regenerated = self.client.post(
            "/api/plans/generate",
            json={"force_regenerate": True, "week_start_date": week_start},
            headers=headers,
        )
        self.assertEqual(regenerated.status_code, 200, regenerated.text)
        groceries = regenerated.json()["groceries"]
        by_name = {g["name"]: g for g in groceries}

        # Old generated items replaced
        self.assertNotIn("Spinach", by_name)
        self.assertNotIn("Chicken", by_name)
        # Manual "Avocados" preserved with user quantity & is_manual=True, AI duplicate "Avocado" skipped
        self.assertIn("Avocados", by_name)
        self.assertNotIn("Avocado", by_name)
        self.assertEqual(by_name["Avocados"]["quantity"], "4")
        self.assertTrue(by_name["Avocados"]["is_manual"])
        self.assertFalse(by_name["Avocados"]["is_purchased"])
        # Checked manual item preserved in same week without re-transferring to pantry
        self.assertIn("Coffee Beans", by_name)
        self.assertTrue(by_name["Coffee Beans"]["is_manual"])
        self.assertTrue(by_name["Coffee Beans"]["is_purchased"])
        self.assertTrue(by_name["Coffee Beans"]["transferred_to_pantry"])
        # Budget of 5 unpurchased counted items respected (1 manual Avocados + 4 generated; Carrots capped)
        unpurchased = [g for g in groceries if not g["is_purchased"]]
        self.assertEqual(len(unpurchased), 5)
        self.assertNotIn("Carrots", by_name)
        self.assertIn("Avocados", structured.call_args.args[1])

    @patch("routers.api.generate_grocery_basket")
    def test_new_week_and_pre_generation_preserve_unpurchased_manual_items(self, basket):
        import time
        from schemas import GroceryItemDto

        day_ms = 86400000
        now_ms = int(time.time() * 1000)
        this_week = now_ms - (now_ms % day_ms)
        last_week = this_week - 7 * day_ms

        # 1. Adding a manual item before any plan exists creates a GROCERIES list and subsequent generate preserves it
        fresh_headers = {"Authorization": "Bearer mock-token-manualfirst@example.com"}
        pre_added = self.client.post(
            "/api/plans/current/groceries",
            json={"name": "Almond Milk", "quantity": "2 cartons", "category": "Dairy & Substitutes"},
            headers=fresh_headers,
        )
        self.assertEqual(pre_added.status_code, 200, pre_added.text)
        self.assertTrue(pre_added.json()["is_manual"])

        basket.return_value = ("Fresh week", [
            GroceryItemDto(name="Oats", quantity="1 tub", category="Staples"),
            GroceryItemDto(name="Almond Milk", quantity="1 carton", category="Dairy & Substitutes"),
        ])
        generated = self.client.post("/api/plans/generate", json={"week_start_date": this_week}, headers=fresh_headers)
        self.assertEqual(generated.status_code, 200, generated.text)
        items = generated.json()["groceries"]
        self.assertEqual([g["name"] for g in items], ["Almond Milk", "Oats"])
        self.assertEqual(items[0]["quantity"], "2 cartons")
        self.assertTrue(items[0]["is_manual"])
        self.assertFalse(items[1]["is_manual"])

        # 2. Rolling over from last week preserves unpurchased manual items but drops last week's purchased manual items
        rollover_headers = {"Authorization": "Bearer mock-token-manualrollover@example.com"}
        basket.return_value = ("Last week", [GroceryItemDto(name="Rice", quantity="1 kg", category="Pantry")])
        self.client.post("/api/plans/generate", json={"week_start_date": last_week}, headers=rollover_headers)
        kept = self.client.post(
            "/api/plans/current/groceries",
            json={"name": "Dark Chocolate", "quantity": "2 bars", "category": "Snacks/Other"},
            headers=rollover_headers,
        ).json()
        bought = self.client.post(
            "/api/plans/current/groceries",
            json={"name": "Dish Soap", "quantity": "1", "category": "Snacks/Other"},
            headers=rollover_headers,
        ).json()
        self.client.post(f"/api/groceries/{bought['id']}/purchase", json={"is_purchased": True}, headers=rollover_headers)

        basket.return_value = ("This week", [GroceryItemDto(name="Lentils", quantity="1 bag", category="Staples")])
        rolled = self.client.post("/api/plans/generate", json={"week_start_date": this_week}, headers=rollover_headers)
        self.assertEqual(rolled.status_code, 200, rolled.text)
        rolled_items = {g["name"]: g for g in rolled.json()["groceries"]}
        self.assertIn("Dark Chocolate", rolled_items)
        self.assertTrue(rolled_items["Dark Chocolate"]["is_manual"])
        self.assertEqual(rolled_items["Dark Chocolate"]["quantity"], kept["quantity"])
        self.assertIn("Lentils", rolled_items)
        self.assertNotIn("Rice", rolled_items)
        self.assertNotIn("Dish Soap", rolled_items)

    def test_cloud_config_loading_and_env_precedence(self):
        from config import Settings

        with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False, encoding="utf-8") as cfg_file:
            json.dump({
                "gcp_project_id": "test-project-123",
                "google_client_id": "test-client-id.apps.googleusercontent.com",
                "openai_secret_version": "projects/test-project-123/secrets/openai/versions/latest",
                "google_places_secret_version": "projects/test-project-123/secrets/places/versions/latest",
                "cloud_sql_connection_name": "test-project-123:us-central1:test-db",
            }, cfg_file)
            cfg_path = cfg_file.name

        try:
            # Empty env vars fall back to cloud_config.json; dev mode keeps local TCP DB URI
            with patch.dict(os.environ, {
                "CLOUD_CONFIG_PATH": cfg_path,
                "ENV": "development",
                "GOOGLE_CLIENT_ID": "",
                "GCP_PROJECT_ID": "",
                "OPENAI_SECRET_VERSION": "",
                "GOOGLE_PLACES_SECRET_VERSION": "",
                "CLOUD_SQL_CONNECTION_NAME": "",
                "DATABASE_URL": "",
            }, clear=False):
                dev_settings = Settings()
                self.assertEqual(dev_settings.GCP_PROJECT_ID, "test-project-123")
                self.assertEqual(dev_settings.GOOGLE_CLIENT_ID, "test-client-id.apps.googleusercontent.com")
                self.assertEqual(dev_settings.OPENAI_SECRET_VERSION, "projects/test-project-123/secrets/openai/versions/latest")
                self.assertEqual(dev_settings.GOOGLE_PLACES_SECRET_VERSION, "projects/test-project-123/secrets/places/versions/latest")
                self.assertEqual(dev_settings.CLOUD_SQL_CONNECTION_NAME, "")
                self.assertIn("@localhost:5432/", dev_settings.sqlalchemy_database_uri)

            # Production loads cloud_sql_connection_name and env vars take precedence
            with patch.dict(os.environ, {
                "CLOUD_CONFIG_PATH": cfg_path,
                "ENV": "production",
                "GOOGLE_CLIENT_ID": "env-override-client.apps.googleusercontent.com",
                "CLOUD_SQL_CONNECTION_NAME": "",
                "DATABASE_URL": "",
            }, clear=False):
                prod_settings = Settings()
                self.assertEqual(prod_settings.GOOGLE_CLIENT_ID, "env-override-client.apps.googleusercontent.com")
                self.assertEqual(prod_settings.CLOUD_SQL_CONNECTION_NAME, "test-project-123:us-central1:test-db")
                self.assertIn("host=/cloudsql/test-project-123:us-central1:test-db", prod_settings.sqlalchemy_database_uri)

            # Missing config file falls back cleanly to empty strings
            with patch.dict(os.environ, {
                "CLOUD_CONFIG_PATH": cfg_path + ".missing",
                "ENV": "development",
                "GOOGLE_CLIENT_ID": "",
                "GCP_PROJECT_ID": "",
                "OPENAI_SECRET_VERSION": "",
                "GOOGLE_PLACES_SECRET_VERSION": "",
                "CLOUD_SQL_CONNECTION_NAME": "",
                "DATABASE_URL": "",
            }, clear=False):
                missing_settings = Settings()
                self.assertEqual(missing_settings.GOOGLE_CLIENT_ID, "")
                self.assertEqual(missing_settings.GCP_PROJECT_ID, "")
        finally:
            try:
                os.remove(cfg_path)
            except OSError:
                pass

if __name__ == "__main__":
    unittest.main()
