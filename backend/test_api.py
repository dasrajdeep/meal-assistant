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
    PantryItemRecord, PlannedMealRecord, User, UserPreference, WeeklyPlanRecord
)

class BackendApiTests(unittest.TestCase):

    @staticmethod
    def fake_mealdb():
        """TheMealDB stand-in whose catalog holds one recipe per plan slot, all listed under the letter 'a'."""
        slots = [(d, t) for d in range(7) for t in ("BREAKFAST", "LUNCH", "DINNER")]
        meals = [
            {"idMeal": str(i + 1), "strMeal": f"{t.title()} {d}", "strCategory": "Breakfast", "strArea": "British",
             "strInstructions": "Cook it.", "strIngredient1": "oats", "strMeasure1": "1 cup"}
            for i, (d, t) in enumerate(slots)
        ] + [{"idMeal": "22", "strMeal": "Alt Lunch", "strCategory": "Beef", "strArea": "British",
              "strInstructions": "Cook it.", "strIngredient1": "beef", "strMeasure1": "1 lb"}]

        class Resp:
            def __init__(self, found):
                self.found = found

            def raise_for_status(self):
                return None

            def json(self):
                return {"meals": self.found or None}

        return lambda url, params=None, **kwargs: Resp(meals if (params or {}).get("f") == "a" else [])

    @staticmethod
    def fake_openai(unfit=(), supplement=None):
        """Routes OpenAI calls: suggestion, recipe summary, grocery and completion steps."""
        calls = []

        class Resp:
            def __init__(self, payload):
                self.payload = payload

            def raise_for_status(self):
                return None

            def json(self):
                return self.payload

        def chat(content):
            return Resp({"choices": [{"message": {"content": json.dumps(content)}}]})

        def post(url, **kwargs):
            calls.append((url, kwargs["json"]))
            prompt = kwargs["json"]["messages"][1]["content"]
            if "Step 1 of 3" in prompt:
                import re
                slots = json.loads(re.search(r"Required slots \(day_of_week, meal_type\): (\[.*\])", prompt).group(1))
                types = ("BREAKFAST", "LUNCH", "DINNER")
                # A recipe already tried is removed from the catalog in the prompt, so pick the alternate.
                pick = lambda d, t: str(d * 3 + types.index(t) + 1)
                return chat({"summary": "Test generated plan", "meals": [
                    {"day_of_week": d, "meal_type": t,
                     "meal_id": pick(d, t) if f"\n{pick(d, t)}|" in "\n" + prompt else "22"}
                    for d, t in slots
                ]})
            if "Step 3 of 3" in prompt:
                title = prompt.split("Recipe: ", 1)[1].split(" (", 1)[0]
                return chat({
                    "fits_restrictions": title not in unfit, "description": "Summary", "instructions": ["Cook"],
                    "servings": 1, "estimated_calories": 300,
                })
            if "Complete this personalized" in prompt:
                return chat(supplement)
            return chat({"groceries": [{"name": "Oats", "quantity": "7 cups", "category": "Pantry"}]})

        post.calls = calls
        return post

    @classmethod
    def setUpClass(cls):
        Base.metadata.create_all(bind=engine)
        engine.echo = False

    def setUp(self):
        import plan_generation
        plan_generation._mealdb_catalog.update(loaded_at=0.0, meals={})
        mealdb = patch("plan_generation.requests.get", side_effect=self.fake_mealdb())
        mealdb.start()
        self.addCleanup(mealdb.stop)
        self.client = TestClient(app)
        with SessionLocal() as db:
            for model in (
                HealthLogRecord, MealLogRecord, AllergyIntoleranceRecord,
                PantryItemRecord, GroceryItemRecord, PlannedMealRecord, WeeklyPlanRecord,
                UserPreference, User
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

    def test_web_index(self):
        response = self.client.get("/")
        self.assertEqual(response.status_code, 200)
        self.assertIn("Welcome to MyMeals", response.text)

    def test_web_core_parity_pages_require_and_render_account(self):
        for path in ("/meals", "/health-checkins", "/allergies", "/pantry"):
            self.assertEqual(self.client.get(path, follow_redirects=False).status_code, 307)

        self.client.cookies.set("user_session", "mock-token-webpages@example.com")
        for path, heading in (("/meals", "Meal Log"), ("/health-checkins", "Health Check-ins"), ("/allergies", "Allergies"), ("/pantry", "Pantry")):
            response = self.client.get(path)
            self.assertEqual(response.status_code, 200, path)
            self.assertIn(heading, response.text)
        pantry_page = self.client.get("/pantry")
        self.assertIn("Suggest recipes", pantry_page.text)
        self.assertIn("ingredients_to_get", pantry_page.text)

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

    @patch("plan_generation.load_openai_api_key", return_value="test-key")
    @patch("plan_generation.requests.post")
    def test_authenticated_plan_generation_persists_shared_plan(self, openai_post, _api_key):
        fake = self.fake_openai()
        openai_post.side_effect = fake
        headers = {"Authorization": "Bearer mock-token-planuser@example.com"}
        response = self.client.post("/api/plans/generate", json={"force_regenerate": True}, headers=headers)

        self.assertEqual(response.status_code, 200, response.text)
        self.assertEqual(response.json()["summary"], "Test generated plan")
        self.assertEqual(len(response.json()["meals"]), 21)
        self.assertEqual(response.json()["groceries"][0]["name"], "Oats")
        first = next(m for m in response.json()["meals"] if m["day_of_week"] == 0 and m["meal_type"] == "BREAKFAST")
        self.assertEqual(first["title"], "Breakfast 0")
        self.assertEqual(first["ingredients"], ["1 cup oats"])
        summaries = [b for _, b in fake.calls if "Step 3 of 3" in b["messages"][1]["content"]]
        self.assertEqual(len(summaries), 21)

        fetch = self.client.get("/api/plans/current", headers=headers)
        self.assertEqual(fetch.status_code, 200)
        self.assertEqual(fetch.json()["id"], response.json()["id"])

    @patch("routers.api.generate_weekly_plan")
    def test_new_week_regenerates_plan_and_current_week_is_reused(self, generate):
        import time
        day_ms = 86400000
        now_ms = int(time.time() * 1000)
        this_week = now_ms - (now_ms % day_ms)
        last_week = this_week - 7 * day_ms
        headers = {"Authorization": "Bearer mock-token-weekuser@example.com"}

        def fake_plan(preferences, week_start, history_text=""):
            from schemas import WeeklyPlanDto
            return WeeklyPlanDto(
                id=0, week_start_date=week_start, summary=f"plan {week_start}", is_active=True,
                meals=[{
                    "day_of_week": d, "meal_type": t, "title": f"{t} {d}", "description": "x",
                    "ingredients": ["a"], "instructions": ["b"], "servings": 1, "estimated_calories": 300,
                } for d in range(7) for t in ("BREAKFAST", "LUNCH", "DINNER")],
                groceries=[],
            )

        generate.side_effect = fake_plan
        old = self.client.post(
            "/api/plans/generate", json={"week_start_date": last_week}, headers=headers)
        self.assertEqual(old.status_code, 200, old.text)

        new = self.client.post(
            "/api/plans/generate", json={"week_start_date": this_week}, headers=headers)
        self.assertEqual(new.status_code, 200, new.text)
        self.assertEqual(new.json()["week_start_date"], this_week)
        self.assertEqual(generate.call_count, 2)

        again = self.client.post(
            "/api/plans/generate", json={"week_start_date": this_week}, headers=headers)
        self.assertEqual(again.json()["id"], new.json()["id"])
        self.assertEqual(generate.call_count, 2)

        bad = self.client.post(
            "/api/plans/generate", json={"week_start_date": this_week - 60 * day_ms}, headers=headers)
        self.assertEqual(bad.status_code, 422)

    @patch("plan_generation._request_openai_json")
    def test_grocery_consolidation_tolerates_bad_rows_and_falls_back(self, request_json):
        from plan_generation import _consolidate_groceries
        from schemas import PlannedMealDto

        meals = [PlannedMealDto(day_of_week=0, meal_type="LUNCH", title="Soup", ingredients=["2 carrots"])]
        request_json.return_value = {"groceries": [
            {"name": "Carrots", "quantity": 2, "category": None}, {"quantity": "1"}, "junk",
        ]}
        groceries = _consolidate_groceries(meals)
        self.assertEqual([(g.name, g.quantity, g.category) for g in groceries], [("Carrots", "2", "Pantry")])

        request_json.return_value = {"groceries": "not a list"}
        self.assertEqual([g.name for g in _consolidate_groceries(meals)], ["2 carrots"])

    @patch("plan_generation.load_openai_api_key", return_value="test-key")
    @patch("plan_generation.requests.post")
    def test_unusable_recipe_is_replaced_with_catalog_alternate(self, openai_post, _api_key):
        fake = self.fake_openai(unfit=("Lunch 4",))
        openai_post.side_effect = fake
        headers = {"Authorization": "Bearer mock-token-alternate@example.com"}
        response = self.client.post("/api/plans/generate", json={"force_regenerate": True}, headers=headers)

        self.assertEqual(response.status_code, 200, response.text)
        lunch = next(m for m in response.json()["meals"] if m["day_of_week"] == 4 and m["meal_type"] == "LUNCH")
        self.assertEqual(lunch["title"], "Alt Lunch")
        self.assertFalse(any("Complete this personalized" in b["messages"][1]["content"]
                             for _, b in fake.calls if "messages" in b))

    @patch("plan_generation.load_openai_api_key", return_value="test-key")
    @patch("plan_generation.requests.post")
    def test_incomplete_plan_response_is_completed_with_targeted_retry(self, openai_post, _api_key):
        fake = self.fake_openai(
            unfit=("Lunch 4", "Alt Lunch"),
            supplement={
                "meals": [{
                    "day_of_week": 4,
                    "meal_type": "LUNCH",
                    "title": "Wednesday Lunch",
                    "description": "Completed missing slot",
                    "ingredients": ["lentils"],
                    "instructions": "Simmer\nServe",
                    "servings": 1,
                }],
                "groceries": [{"name": "Lentils", "quantity": "1 cup", "category": "Pantry"}],
            },
        )
        openai_post.side_effect = fake

        from plan_generation import generate_weekly_plan

        preferences = type("Preferences", (), {
            "primary_goal": "Balanced",
            "native_cuisine": "",
            "staple_foods": "",
            "breakfast_preferences": "",
            "typical_ingredients": "",
            "preferred_recipe_sources": "",
            "custom_notes": "",
            "daily_calories": 2200,
        })()
        plan = generate_weekly_plan(preferences, 1700000000000)

        self.assertEqual(len(plan.meals), 21)
        self.assertIn((4, "LUNCH"), {(meal.day_of_week, meal.meal_type) for meal in plan.meals})
        self.assertEqual(plan.groceries[0].name, "Lentils")
        completion = [body for url, body in fake.calls if "messages" in body and "Complete this personalized" in body["messages"][1]["content"]]
        self.assertEqual(len(completion), 1)
        self.assertIn('[4, "LUNCH"]', completion[0]["messages"][1]["content"])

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

    def test_dashboard_exposes_plan_week_start_for_past_day_locking(self):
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
        self.assertIn("PLAN_WEEK_START = 1700000000000", page.text)
        self.assertIn("lockPastDays", page.text)

    @patch("plan_generation.load_openai_api_key", return_value="test-key")
    @patch("plan_generation.requests.post")
    def test_generation_prompt_includes_eaten_meals_feedback_and_allergies(self, openai_post, _api_key):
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

        meals = [
            {"day_of_week": d, "meal_type": t, "title": f"{t} {d}", "ingredients": ["x"], "instructions": ["y"]}
            for d in range(7) for t in ("BREAKFAST", "LUNCH", "DINNER")
        ]

        fake = self.fake_openai()
        openai_post.side_effect = fake
        response = self.client.post("/api/plans/generate", json={"force_regenerate": True}, headers=headers)
        self.assertEqual(response.status_code, 200, response.text)
        prompt = next(body for url, body in fake.calls if "messages" in body)["messages"][1]["content"]
        self.assertIn("Zesty Chickpea Curry", prompt)
        self.assertIn("Needed less chili", prompt)
        self.assertIn("Sesame", prompt)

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

if __name__ == "__main__":
    unittest.main()
