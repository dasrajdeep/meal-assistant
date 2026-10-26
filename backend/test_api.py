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
    PlannedMealRecord, User, UserPreference, WeeklyPlanRecord
)

class BackendApiTests(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        Base.metadata.create_all(bind=engine)
        engine.echo = False

    def setUp(self):
        self.client = TestClient(app)
        with SessionLocal() as db:
            for model in (
                HealthLogRecord, MealLogRecord, AllergyIntoleranceRecord,
                GroceryItemRecord, PlannedMealRecord, WeeklyPlanRecord,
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
        for path in ("/meals", "/health-checkins", "/allergies"):
            self.assertEqual(self.client.get(path, follow_redirects=False).status_code, 307)

        self.client.cookies.set("user_session", "mock-token-webpages@example.com")
        for path, heading in (("/meals", "Meal Log"), ("/health-checkins", "Health Check-ins"), ("/allergies", "Allergies")):
            response = self.client.get(path)
            self.assertEqual(response.status_code, 200, path)
            self.assertIn(heading, response.text)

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

    @patch("plan_generation.requests.post")
    def test_authenticated_plan_generation_persists_shared_plan(self, openai_post):
        meals = [
            {
                "day_of_week": day,
                "meal_type": meal_type,
                "title": f"{meal_type.title()} {day}",
                "description": "Simple test recipe",
                "ingredients": ["1 cup oats"],
                "instructions": ["Cook until ready"],
                "servings": 1,
                "estimated_calories": 300,
            }
            for day in range(7)
            for meal_type in ("BREAKFAST", "LUNCH", "DINNER")
        ]

        class FakeOpenAIResponse:
            def raise_for_status(self):
                return None

            def json(self):
                return {"choices": [{"message": {"content": json.dumps({
                    "summary": "Test generated plan",
                    "meals": meals,
                    "groceries": [{"name": "Oats", "quantity": "7 cups", "category": "Pantry"}],
                })}}]}

        openai_post.return_value = FakeOpenAIResponse()
        headers = {"Authorization": "Bearer mock-token-planuser@example.com"}
        response = self.client.post("/api/plans/generate", json={"force_regenerate": True}, headers=headers)

        self.assertEqual(response.status_code, 200, response.text)
        self.assertEqual(response.json()["summary"], "Test generated plan")
        self.assertEqual(len(response.json()["meals"]), 21)
        self.assertEqual(response.json()["groceries"][0]["name"], "Oats")
        openai_post.assert_called_once()

        fetch = self.client.get("/api/plans/current", headers=headers)
        self.assertEqual(fetch.status_code, 200)
        self.assertEqual(fetch.json()["id"], response.json()["id"])

    @patch("plan_generation.load_openai_api_key", return_value="test-key")
    @patch("plan_generation.requests.post")
    def test_incomplete_plan_response_is_completed_with_targeted_retry(self, openai_post, _api_key):
        meals = [
            {
                "day_of_week": day,
                "meal_type": meal_type,
                "title": f"{meal_type.title()} {day}",
                "description": "Simple recipe",
                "ingredients": ["ingredient"],
                "instructions": ["Cook"],
                "servings": 1,
            }
            for day in range(7)
            for meal_type in ("BREAKFAST", "LUNCH", "DINNER")
            if not (day == 4 and meal_type == "LUNCH")
        ]

        class FakeOpenAIResponse:
            def __init__(self, content):
                self.content = content

            def raise_for_status(self):
                return None

            def json(self):
                return {"choices": [{"message": {"content": json.dumps(self.content)}}]}

        openai_post.side_effect = [
            FakeOpenAIResponse({
                "summary": "Seven-day plan",
                "meals": meals,
                "groceries": [{"name": "Ingredient", "quantity": "as needed", "category": "Pantry"}],
            }),
            FakeOpenAIResponse({
                "meals": [{
                    "day_of_week": 4,
                    "meal_type": "LUNCH",
                    "title": "Wednesday Lunch",
                    "description": "Completed missing slot",
                    "ingredients": ["lentils"],
                    "instructions": ["Simmer"],
                    "servings": 1,
                }],
                "groceries": [{"name": "Lentils", "quantity": "1 cup", "category": "Pantry"}],
            }),
        ]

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
        self.assertEqual(openai_post.call_count, 2)
        self.assertIn('"day_of_week": 4', openai_post.call_args_list[1].kwargs["json"]["messages"][1]["content"])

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
            "daily_calories": 2800
        }
        put_resp = self.client.put("/api/user/preferences", json=put_payload, headers=headers)
        self.assertEqual(put_resp.status_code, 200)
        self.assertEqual(put_resp.json()["primary_goal"], "Gain Weight")
        self.assertEqual(put_resp.json()["preferred_recipe_sources"], "allrecipes.com")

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
                    "source_url": "https://allrecipes.com/toast",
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
        self.assertEqual(saved_data["meals"][0]["source_url"], "https://allrecipes.com/toast")

        # Fetch current plan
        fetch_resp = self.client.get("/api/plans/current", headers=headers)
        self.assertEqual(fetch_resp.status_code, 200)
        fetched_data = fetch_resp.json()
        self.assertEqual(fetched_data["summary"], "Mediterranean Muscle Plan")
        self.assertEqual(len(fetched_data["groceries"]), 1)
        self.assertEqual(fetched_data["groceries"][0]["name"], "Eggs")

if __name__ == "__main__":
    unittest.main()
