import json
import logging
import os
import string
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta
from pathlib import Path

import requests

from schemas import (
    GroceryItemDto, PantryItemDto, PlannedMealDto, RecipeIngredientDto,
    RecipeSuggestionDto, RecipeSuggestionRequest, WeeklyPlanDto,
)
from config import settings

logger = logging.getLogger(__name__)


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


def suggest_recipes(preferences, pantry_items: list[PantryItemDto], allergies: list[str], request: RecipeSuggestionRequest) -> list[RecipeSuggestionDto]:
    if not pantry_items:
        raise PlanGenerationError("Add ingredients to your pantry before requesting recipe suggestions.")

    inventory = [
        {"name": item.name, "quantity": item.quantity, "category": item.category}
        for item in pantry_items
    ]
    prompt = f"""Suggest {request.count} practical recipes based primarily on this user's pantry.
Only suggest ingredients from the pantry in ingredients_available if they are explicitly
listed there. Put every other ingredient in ingredients_to_get. Each recipe may need at
most {request.max_additional_ingredients} additional ingredients. If that limit is zero,
use pantry items only. Do not invent pantry contents. Avoid all listed allergens.
{f"Focus on meal type: {request.meal_type}." if request.meal_type else "Choose a useful variety of meal types."}

Pantry inventory:
{json.dumps(inventory)}

Preferences: goal={preferences.primary_goal}; cuisine={preferences.native_cuisine or 'any'};
notes={preferences.custom_notes or 'none'}.
Active allergens to exclude: {json.dumps(allergies)}

Return JSON only with this shape:
{{"recipes":[{{
  "title":"...", "description":"...", "meal_type":"BREAKFAST|LUNCH|DINNER|SNACK|OTHER",
  "prep_time_minutes":10, "cook_time_minutes":20, "servings":2,
  "ingredients_available":[{{"name":"exact pantry ingredient name", "quantity":"1 cup"}}],
  "ingredients_to_get":[{{"name":"ingredient not in pantry", "quantity":"2"}}],
  "instructions":["..."], "rationale":"why this fits the pantry and preferences"
}}]}}
"""
    result = _request_openai_json(
        "You are a resourceful recipe planner. Return valid JSON only, and never claim an ingredient is available unless it appears in the supplied inventory.",
        prompt,
        max_completion_tokens=7000,
    )
    recipes = result.get("recipes", [])
    if not isinstance(recipes, list):
        raise PlanGenerationError("OpenAI returned an invalid recipe suggestion list.")

    pantry_by_key = {_ingredient_key(item.name): item for item in pantry_items}
    suggestions = []
    for raw_recipe in recipes[:request.count]:
        if not isinstance(raw_recipe, dict):
            continue
        try:
            recipe = RecipeSuggestionDto.model_validate(raw_recipe)
        except ValueError as exc:
            raise PlanGenerationError("OpenAI returned an invalid recipe suggestion.") from exc

        available = []
        additional = list(recipe.ingredients_to_get)
        for ingredient in recipe.ingredients_available:
            pantry_match = pantry_by_key.get(_ingredient_key(ingredient.name))
            if pantry_match:
                available.append(RecipeIngredientDto(
                    name=pantry_match.name,
                    quantity=ingredient.quantity or pantry_match.quantity,
                ))
            else:
                additional.append(ingredient)
        if len(additional) > request.max_additional_ingredients:
            additional = additional[:request.max_additional_ingredients]
        recipe = recipe.model_copy(update={
            "ingredients_available": available,
            "ingredients_to_get": additional,
        })
        suggestions.append(recipe)

    if not suggestions:
        raise PlanGenerationError("No valid recipes were returned. Please try again.")
    return suggestions


def _ingredient_key(name: str) -> str:
    return " ".join("".join(char.lower() if char.isalnum() else " " for char in name).split())


def current_week_start_timestamp() -> int:
    local_today = datetime.now().astimezone().replace(hour=0, minute=0, second=0, microsecond=0)
    days_since_saturday = (local_today.weekday() - 5) % 7
    return int((local_today - timedelta(days=days_since_saturday)).timestamp() * 1000)


def build_history_context(eaten: list[dict], feedback: list[dict], allergies: list[dict], symptoms: list[dict]) -> str:
    sections = []
    if eaten:
        lines = []
        for meal in eaten:
            note = f" (adjusted: {meal['adjustments']})" if meal.get("adjustments") else ""
            ingredients = ", ".join(meal.get("ingredients") or [])[:120]
            lines.append(f"- {meal['title']} [{meal['source']}]{note}" + (f" - {ingredients}" if ingredients else ""))
        sections.append("Meals the user recently ate, newest first:\n" + "\n".join(lines))
    if feedback:
        sections.append("Feedback the user gave on past planned meals:\n" + "\n".join(
            f"- {item['title']}: {item['feedback']}" for item in feedback
        ))
    if allergies:
        sections.append("Active allergies and intolerances (never include these):\n" + "\n".join(
            f"- {item['allergen']} ({item['severity']})" for item in allergies
        ))
    if symptoms:
        sections.append("Recent symptom check-ins:\n" + "\n".join(
            f"- {item['meal'] or 'Unspecified meal'}: {item['digestion']}"
            + (f"; symptoms: {', '.join(item['symptoms'])}" if item['symptoms'] else "")
            for item in symptoms
        ))
    if not sections:
        return ""
    return (
        "HISTORY (use it to personalize the plan): avoid repeating recently eaten dishes verbatim, favor styles "
        "and ingredients of meals the user ate without changes, apply their feedback, exclude allergens, and "
        "avoid ingredients plausibly linked to reported symptoms without making medical claims.\n\n"
        + "\n\n".join(sections)
    )


MEALDB_CATALOG_TTL_SECONDS = 86400
_mealdb_catalog: dict = {"loaded_at": 0.0, "meals": {}}


def _mealdb_get(path: str, **params) -> list[dict]:
    key = os.getenv("THEMEALDB_API_KEY", "").strip() or "1"
    response = requests.get(f"https://www.themealdb.com/api/json/v1/{key}/{path}", params=params, timeout=20)
    response.raise_for_status()
    return response.json().get("meals") or []


def _load_mealdb_catalog() -> dict[str, dict]:
    """All TheMealDB recipes keyed by id, cached because the API only lists meals by first letter."""
    if _mealdb_catalog["meals"] and time.time() - _mealdb_catalog["loaded_at"] < MEALDB_CATALOG_TTL_SECONDS:
        return _mealdb_catalog["meals"]
    try:
        with ThreadPoolExecutor(max_workers=8) as pool:
            pages = list(pool.map(lambda letter: _mealdb_get("search.php", f=letter), string.ascii_lowercase))
    except (requests.RequestException, ValueError) as exc:
        raise PlanGenerationError("TheMealDB recipe search is unavailable. Please try again.") from exc
    meals = {meal["idMeal"]: meal for page in pages for meal in page}
    if not meals:
        raise PlanGenerationError("TheMealDB returned no recipes. Please try again.")
    _mealdb_catalog.update(loaded_at=time.time(), meals=meals)
    return meals


REQUIRED_SLOTS = [(day, meal_type) for day in range(7) for meal_type in ("BREAKFAST", "LUNCH", "DINNER")]
MAX_SELECTION_ROUNDS = 3


def _as_list(value) -> list[str]:
    """The model sometimes returns steps or ingredients as one string instead of a list."""
    if isinstance(value, str):
        return [line.strip() for line in value.splitlines() if line.strip()]
    return [str(item) for item in value] if isinstance(value, list) else []


def _propose_meal_ideas(
    preferences_text: str, catalog: dict[str, dict], slots: list[tuple[int, str]], excluded_ids: set[str],
) -> dict:
    options = "\n".join(
        f"{meal['idMeal']}|{meal['strMeal']}|{meal.get('strCategory') or ''}|{meal.get('strArea') or ''}"
        for meal in catalog.values() if meal.get("strCategory") != "Dessert" and meal["idMeal"] not in excluded_ids
    )
    prompt = f"""Step 1 of 3: suggest meals for a seven-day plan by choosing recipes from the catalog below.
The week starts Saturday: day_of_week 0 Saturday, 1 Sunday, 2 Monday, 3 Tuesday, 4 Wednesday, 5 Thursday, 6 Friday.
Return exactly one entry for each of the required slots, each with a different meal_id copied from the catalog
(format id|name|category|area). Pick suitable recipes for each meal type, fit the user's goal, restrictions, allergies
and history, never choose a recipe containing a listed allergen, and vary cuisines and main ingredients.
Required slots (day_of_week, meal_type): {json.dumps(slots)}

User preferences:
{preferences_text}

Catalog:
{options}

Return JSON only: {{"summary":"short weekly summary","meals":[{{"day_of_week":0,"meal_type":"BREAKFAST","meal_id":"52771"}}]}}
"""
    return _request_openai_json(
        "You are a careful meal planner. Return valid JSON only.", prompt, max_completion_tokens=4000,
    )


def _mealdb_ingredients(meal: dict) -> list[str]:
    items = []
    for number in range(1, 21):
        name = (meal.get(f"strIngredient{number}") or "").strip()
        if name:
            items.append(f"{(meal.get(f'strMeasure{number}') or '').strip()} {name}".strip())
    return items


def _summarize_recipe(meal: dict, preferences_text: str) -> dict | None:
    """Condense a TheMealDB recipe for a meal card; None if it conflicts with the user's restrictions."""
    ingredients = _mealdb_ingredients(meal)
    prompt = f"""Step 3 of 3: summarize this recipe for a small meal card.
Recipe: {meal['strMeal']} ({meal.get('strCategory') or ''}, {meal.get('strArea') or ''})
Ingredients: {json.dumps(ingredients)}
Instructions: {(meal.get('strInstructions') or '')[:4000]}

User preferences and restrictions:
{preferences_text}

Set fits_restrictions to false if the recipe contains any listed allergen or violates a stated dietary restriction.
Otherwise write a 1-2 sentence description, at most 6 short instruction steps that stay faithful to the recipe,
and per-serving estimates. Return JSON only: {{"fits_restrictions":true,"description":"...","instructions":["..."],
"prep_time_minutes":10,"cook_time_minutes":15,"servings":2,"estimated_calories":400,"estimated_sugar_grams":5,
"estimated_protein_grams":25,"estimated_carbs_grams":35,"estimated_fat_grams":14,"rationale":"why this fits the user"}}
"""
    try:
        summary = _request_openai_json(
            "You summarize recipes faithfully and never invent ingredients. Return valid JSON only.", prompt,
            max_completion_tokens=1500,
        )
    except PlanGenerationError as exc:
        logger.warning("Could not summarize recipe %r: %s", meal["strMeal"], exc)
        return None
    summary["instructions"] = _as_list(summary.get("instructions"))
    if summary.get("fits_restrictions") is False or not summary["instructions"] or not ingredients:
        return None
    summary["title"] = meal["strMeal"]
    summary["ingredients"] = ingredients
    return summary


def _build_plan_from_mealdb(preferences_text: str) -> dict:
    catalog = _load_mealdb_catalog()
    filled: dict[tuple[int, str], dict] = {}
    tried_ids: set[str] = set()
    plan_summary = ""

    # Slots whose recipe was unusable (e.g. contains an allergen) get alternates before any free-form fallback.
    for _ in range(MAX_SELECTION_ROUNDS):
        missing = [slot for slot in REQUIRED_SLOTS if slot not in filled]
        if not missing:
            break
        try:
            ideas = _propose_meal_ideas(preferences_text, catalog, missing, tried_ids)
        except PlanGenerationError:
            if not filled:
                raise
            break
        plan_summary = plan_summary or ideas.get("summary") or ""
        chosen, round_ids = [], set()
        for idea in ideas.get("meals", []):
            if not isinstance(idea, dict):
                continue
            slot = (idea.get("day_of_week"), str(idea.get("meal_type", "")).upper())
            meal_id = str(idea.get("meal_id", ""))
            if (slot not in missing or meal_id not in catalog or meal_id in tried_ids or meal_id in round_ids
                    or any(slot == picked[0] for picked in chosen)):
                continue
            round_ids.add(meal_id)
            chosen.append((slot, catalog[meal_id]))
        if not chosen:
            break
        tried_ids |= round_ids

        with ThreadPoolExecutor(max_workers=8) as pool:
            summaries = list(pool.map(lambda item: _summarize_recipe(item[1], preferences_text), chosen))
        for (slot, _), summary in zip(chosen, summaries):
            if summary:
                filled[slot] = {**summary, "day_of_week": slot[0], "meal_type": slot[1]}

    logger.info("Selected %d of %d recipes from TheMealDB", len(filled), len(REQUIRED_SLOTS))
    return {"summary": plan_summary or "Personalized weekly meal plan", "meals": list(filled.values())}


def _clean_groceries(items) -> list[GroceryItemDto]:
    """Keep usable grocery rows; the model sometimes returns numbers for quantity or null categories."""
    cleaned = []
    for item in items if isinstance(items, list) else []:
        if isinstance(item, dict) and str(item.get("name") or "").strip():
            cleaned.append(GroceryItemDto(
                name=str(item["name"]).strip(),
                quantity=str(item.get("quantity") or "").strip(),
                category=str(item.get("category") or "Pantry").strip(),
            ))
    return cleaned


def _consolidate_groceries(meals: list[PlannedMealDto], pantry_items: list[PantryItemDto] = None) -> list[GroceryItemDto]:
    pantry_context = ""
    if pantry_items:
        pantry_list = [{"name": p.name, "quantity": p.quantity} for p in pantry_items]
        pantry_context = (
            f"\n\nUser's current pantry stock: {json.dumps(pantry_list)}\n"
            "INSTRUCTION: Deduct or omit ingredients that the user already has on hand in their pantry. "
            "Only include ingredients and quantities that the user still needs to purchase."
        )

    try:
        result = _request_openai_json(
            "You build consolidated grocery lists. Return valid JSON only.",
            "Consolidate these meal ingredients into one weekly grocery list, merging duplicates. Use categories "
            "Produce, Meats & Proteins, Dairy & Substitutes, Pantry, or Snacks/Other."
            + pantry_context + "\nMeal ingredients:\n"
            + json.dumps([{"title": m.title, "ingredients": m.ingredients} for m in meals])
            + '\nReturn {"groceries":[{"name":"...","quantity":"weekly amount","category":"Produce"}]}.',
            max_completion_tokens=8000,
        )
        groceries = _clean_groceries(result.get("groceries"))
    except PlanGenerationError as exc:
        logger.warning("Grocery consolidation failed, using the raw ingredient list: %s", exc)
        groceries = []
    if groceries:
        return groceries
    # A plan with every ingredient listed is better than failing after all recipes were found.
    return _clean_groceries([
        {"name": ingredient} for meal in meals for ingredient in meal.ingredients
    ])


def generate_weekly_plan(
    preferences,
    week_start_date: int,
    history_text: str = "",
    pantry_items: list[PantryItemDto] = None
) -> WeeklyPlanDto:
    load_openai_api_key()
    preferences_text = "\n".join([
        f"Primary goal: {preferences.primary_goal}",
        f"Cuisine: {preferences.native_cuisine or 'Any'}",
        f"Staple foods: {preferences.staple_foods or 'Not specified'}",
        f"Typical ingredients: {preferences.typical_ingredients or 'Not specified'}",
        f"Additional notes and dietary restrictions: {preferences.custom_notes or 'None specified'}",
        f"Daily calorie target: {preferences.daily_calories or 2200}",
    ])
    if history_text:
        preferences_text += "\n\n" + history_text
    try:
        generated = _build_plan_from_mealdb(preferences_text)
        plan = WeeklyPlanDto.model_validate({
            "week_start_date": week_start_date,
            "summary": generated.get("summary", "Personalized weekly meal plan"),
            "is_active": True,
            "meals": generated.get("meals", []),
            "groceries": [],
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
estimated_fat_grams, rationale. Recalculate the consolidated grocery
list for the complete plan, including existing and newly supplied meals.
"""
        try:
            supplement = _request_openai_json(
                "You complete missing meal-plan entries. Return valid JSON only.",
                completion_prompt,
                max_completion_tokens=12000,
            )
            supplement_meals = [
                PlannedMealDto.model_validate({
                    **item,
                    "ingredients": _as_list(item.get("ingredients")),
                    "instructions": _as_list(item.get("instructions")),
                })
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

        completed_groceries = _clean_groceries(supplement.get("groceries")) or plan.groceries
        plan = plan.model_copy(update={"meals": completed_meals, "groceries": completed_groceries})

    if not plan.groceries:
        plan = plan.model_copy(update={"groceries": _consolidate_groceries(plan.meals, pantry_items)})

    return plan
