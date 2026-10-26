import json
import os
from datetime import datetime, timedelta
from pathlib import Path

import requests

from schemas import GroceryItemDto, PlannedMealDto, WeeklyPlanDto
from config import settings


class PlanGenerationError(Exception):
    pass


def load_openai_api_key() -> str:
    api_key = os.getenv("OPENAI_API_KEY", "").strip()
    if api_key:
        return api_key

    if settings.ENV != "development":
        if not settings.OPENAI_SECRET_VERSION:
            raise PlanGenerationError("OpenAI credentials are not configured on the server.")
        try:
            from google.cloud import secretmanager

            secret = secretmanager.SecretManagerServiceClient().access_secret_version(
                request={"name": settings.OPENAI_SECRET_VERSION}
            )
            api_key = secret.payload.data.decode("utf-8").strip()
            if api_key:
                return api_key
        except Exception as exc:
            raise PlanGenerationError("OpenAI credentials are unavailable on the server.") from exc
        raise PlanGenerationError("OpenAI credentials are not configured on the server.")

    config_path = Path(os.getenv(
        "LLM_CONFIG_PATH",
        str(Path(__file__).resolve().parent.parent / "llm.json"),
    ))
    try:
        config = json.loads(config_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise PlanGenerationError("OpenAI credentials are not configured on the server.") from exc

    if config.get("provider", "openai").lower() != "openai":
        raise PlanGenerationError("The configured LLM provider is not supported for meal generation.")

    api_key = config.get("api_key", "").strip()
    if not api_key:
        raise PlanGenerationError("OpenAI credentials are not configured on the server.")
    return api_key


def _request_openai_json(
    system_prompt: str,
    user_prompt: str,
    max_completion_tokens: int = 4000,
) -> dict:
    try:
        response = requests.post(
            "https://api.openai.com/v1/chat/completions",
            headers={"Authorization": f"Bearer {load_openai_api_key()}"},
            json={
                "model": "gpt-4o",
                "messages": [
                    {"role": "system", "content": system_prompt},
                    {"role": "user", "content": user_prompt},
                ],
                "response_format": {"type": "json_object"},
                "max_completion_tokens": max_completion_tokens,
                "temperature": 0.7,
            },
            timeout=120,
        )
        response.raise_for_status()
        content = response.json()["choices"][0]["message"]["content"]
        return json.loads(content)
    except PlanGenerationError:
        raise
    except requests.RequestException as exc:
        raise PlanGenerationError("OpenAI could not complete the request. Please try again.") from exc
    except (KeyError, IndexError, TypeError, ValueError) as exc:
        raise PlanGenerationError("OpenAI returned invalid data. Please try again.") from exc


def customize_meal(meal, preferences, allergies: list[str], feedback: str) -> dict:
    prompt = f"""Update this planned meal to satisfy the user's request while retaining complete ingredients and cooking instructions.
User feedback: {feedback}
Health goal: {preferences.primary_goal}
Cuisine: {preferences.native_cuisine or 'Any'}
Preferred recipe sources: {preferences.preferred_recipe_sources or 'None'}
Allergens to exclude: {', '.join(allergies) or 'None reported'}
Current meal: {json.dumps({
    'meal_type': meal.meal_type,
    'title': meal.title,
    'description': meal.description,
    'ingredients': meal.ingredients,
    'instructions': meal.instructions,
    'prep_time_minutes': meal.prep_time_minutes,
    'cook_time_minutes': meal.cook_time_minutes,
    'servings': meal.servings,
    'estimated_calories': meal.estimated_calories,
    'estimated_sugar_grams': meal.estimated_sugar_grams,
    'estimated_protein_grams': meal.estimated_protein_grams,
    'estimated_carbs_grams': meal.estimated_carbs_grams,
    'estimated_fat_grams': meal.estimated_fat_grams,
    'rationale': meal.rationale,
})}
Return only a JSON object using snake_case keys matching the meal fields.
"""
    return _request_openai_json(
        "You are a practical meal-planning chef. Return valid JSON only.",
        prompt,
    )


def analyze_allergy_feedback(events: list[dict], known_allergens: list[str]) -> list[dict]:
    if not events:
        return []
    result = _request_openai_json(
        "You identify possible food triggers cautiously. Never diagnose. Return valid JSON only.",
        "Review these meal and symptom events and suggest only plausible repeated food triggers. "
        "Use SUSPECTED severity and clearly label evidence as a hypothesis. Do not repeat known allergens. "
        f"Known allergens: {json.dumps(known_allergens)}\n"
        f"Events: {json.dumps(events)}\n"
        'Return {"detected_items":[{"allergen":"...","severity":"SUSPECTED","reason":"..."}]}.',
    )
    items = result.get("detected_items", [])
    if not isinstance(items, list):
        raise PlanGenerationError("OpenAI returned invalid allergy analysis.")
    return [
        {"allergen": str(item["allergen"]), "severity": "SUSPECTED", "detected_reason": str(item["reason"])}
        for item in items
        if isinstance(item, dict) and item.get("allergen") and item.get("reason")
    ]


def current_week_start_timestamp() -> int:
    local_today = datetime.now().astimezone().replace(hour=0, minute=0, second=0, microsecond=0)
    days_since_saturday = (local_today.weekday() - 5) % 7
    return int((local_today - timedelta(days=days_since_saturday)).timestamp() * 1000)


def generate_weekly_plan(preferences, week_start_date: int) -> WeeklyPlanDto:
    api_key = load_openai_api_key()
    preferences_text = "\n".join([
        f"Primary goal: {preferences.primary_goal}",
        f"Cuisine: {preferences.native_cuisine or 'Any'}",
        f"Staple foods: {preferences.staple_foods or 'Not specified'}",
        f"Breakfast preferences: {preferences.breakfast_preferences or 'Not specified'}",
        f"Typical ingredients: {preferences.typical_ingredients or 'Not specified'}",
        f"Preferred recipe sources: {preferences.preferred_recipe_sources or 'Not specified'}",
        f"Additional notes and dietary restrictions: {preferences.custom_notes or 'None specified'}",
        f"Daily calorie target: {preferences.daily_calories or 2200}",
    ])
    prompt = f"""Create a practical, personalized seven-day meal plan.
The week starts Saturday. Set day_of_week to 0 for Saturday, 1 Sunday, 2 Monday,
3 Tuesday, 4 Wednesday, 5 Thursday, and 6 Friday.

REQUIRED: Return exactly 21 meal objects in the meals array: one BREAKFAST, one
LUNCH, and one DINNER for each day 0 through 6. Each object is one meal only;
do not combine meals, group multiple meals in one object, omit a day, or substitute
a SNACK for a required meal. Optional snacks may be added as additional objects
only after all 21 required meals are present. Respect all stated dietary restrictions
and avoid claiming medical outcomes.

User preferences:
{preferences_text}

Return only a JSON object with this exact shape. The single object below illustrates
one array entry; repeat it with the correct day_of_week and meal_type for every
required slot (21 entries minimum, not one entry):
{{
  "summary": "short weekly summary",
  "meals": [{{
    "day_of_week": 0,
    "meal_type": "BREAKFAST",
    "title": "meal name",
    "description": "brief description",
    "ingredients": ["quantity and ingredient"],
    "instructions": ["clear cooking step"],
    "prep_time_minutes": 10,
    "cook_time_minutes": 15,
    "servings": 1,
    "estimated_calories": 400,
    "estimated_sugar_grams": 5,
    "estimated_protein_grams": 25,
    "estimated_carbs_grams": 35,
    "estimated_fat_grams": 14,
    "rationale": "brief preference-based reason",
    "source_url": null
  }}],
  "groceries": [{{"name": "ingredient", "quantity": "weekly amount", "category": "Produce"}}]
}}
Use meal_type values BREAKFAST, LUNCH, DINNER, or SNACK. Consolidate groceries
across all meals and use categories Produce, Meats & Proteins, Dairy & Substitutes,
Pantry, or Snacks/Other. Use numeric values or null for nutrition/time fields.
"""

    try:
        response = requests.post(
            "https://api.openai.com/v1/chat/completions",
            headers={"Authorization": f"Bearer {api_key}"},
            json={
                "model": "gpt-4o",
                "messages": [
                    {"role": "system", "content": "You are a careful meal planner. Return valid JSON only."},
                    {"role": "user", "content": prompt},
                ],
                "response_format": {"type": "json_object"},
                "max_completion_tokens": 12000,
                "temperature": 0.7,
            },
            timeout=150,
        )
        response.raise_for_status()
        content = response.json()["choices"][0]["message"]["content"]
        generated = json.loads(content)
        plan = WeeklyPlanDto.model_validate({
            "week_start_date": week_start_date,
            "summary": generated.get("summary", "Personalized weekly meal plan"),
            "is_active": True,
            "meals": generated.get("meals", []),
            "groceries": generated.get("groceries", []),
        })
    except requests.RequestException as exc:
        raise PlanGenerationError("OpenAI could not generate the plan. Please try again.") from exc
    except (KeyError, IndexError, TypeError, ValueError) as exc:
        raise PlanGenerationError("OpenAI returned an invalid meal plan. Please try again.") from exc

    if any(meal.day_of_week not in range(7) for meal in plan.meals):
        raise PlanGenerationError("OpenAI returned an invalid day in the meal plan. Please try again.")

    expected_meals = {
        (day, meal_type)
        for day in range(7)
        for meal_type in ("BREAKFAST", "LUNCH", "DINNER")
    }
    existing_meals = {(meal.day_of_week, meal.meal_type.upper()) for meal in plan.meals}
    missing_meals = expected_meals - existing_meals
    if missing_meals:
        missing_slots = sorted(missing_meals)
        existing_context = [
            {
                "day_of_week": meal.day_of_week,
                "meal_type": meal.meal_type,
                "title": meal.title,
                "ingredients": meal.ingredients,
            }
            for meal in plan.meals
        ]
        completion_prompt = f"""Complete this personalized weekly meal plan by returning only the missing meal objects.
The initial response omitted required slots. Return exactly one meal object for each
missing slot listed below, preserving all existing meals and never repeating a slot.
Required missing (day_of_week, meal_type) slots: {json.dumps(missing_slots)}
Existing plan meals for grocery-list context: {json.dumps(existing_context)}
User preferences:
{preferences_text}

Return a JSON object with keys "meals" and "groceries". Each missing meal must use
the full meal schema: day_of_week, meal_type, title, description, ingredients,
instructions, prep_time_minutes, cook_time_minutes, servings, estimated_calories,
estimated_sugar_grams, estimated_protein_grams, estimated_carbs_grams,
estimated_fat_grams, rationale, source_url. Recalculate the consolidated grocery
list for the complete plan, including existing and newly supplied meals.
"""
        try:
            supplement = _request_openai_json(
                "You complete missing meal-plan entries. Return valid JSON only.",
                completion_prompt,
                max_completion_tokens=12000,
            )
            supplement_meals = [
                PlannedMealDto.model_validate(item)
                for item in supplement.get("meals", [])
                if isinstance(item, dict)
            ]
        except (PlanGenerationError, TypeError, ValueError) as exc:
            raise PlanGenerationError(
                "The generated plan was incomplete and could not be completed. Please try again."
            ) from exc

        supplement_by_slot = {
            (meal.day_of_week, meal.meal_type.upper()): meal
            for meal in supplement_meals
            if (meal.day_of_week, meal.meal_type.upper()) in missing_meals
        }
        completed_meals = plan.meals + list(supplement_by_slot.values())
        completed_slots = {(meal.day_of_week, meal.meal_type.upper()) for meal in completed_meals}
        if not expected_meals.issubset(completed_slots):
            still_missing = sorted(expected_meals - completed_slots)
            raise PlanGenerationError(
                "The generated plan is still missing required meals: "
                + ", ".join(f"day {day} {meal_type.lower()}" for day, meal_type in still_missing)
                + ". Please try again."
            )

        completed_groceries = plan.groceries
        supplement_groceries = supplement.get("groceries", [])
        if supplement_groceries:
            try:
                completed_groceries = [
                    GroceryItemDto.model_validate(item)
                    for item in supplement_groceries
                ]
            except (TypeError, ValueError) as exc:
                raise PlanGenerationError(
                    "The generated plan could not complete its grocery list. Please try again."
                ) from exc
        plan = plan.model_copy(update={"meals": completed_meals, "groceries": completed_groceries})

    return plan