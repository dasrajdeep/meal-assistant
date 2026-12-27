import json
import logging
import os
from contextvars import copy_context
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta
from pathlib import Path
from typing import Literal

import requests
from pydantic import BaseModel

from schemas import (
    GroceryItemDto, PantryItemDto, PlannedMealDto, RecipeIngredientDto,
    RecipeSuggestionDto, RecipeSuggestionRequest, WeeklyPlanDto,
    PersonaSummary, MealIdeaDto, MealIdeaRequest,
)
from config import settings
from debug_prompts import capture_prompt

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
        capture_prompt("gpt-4o", system_prompt, user_prompt)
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
        sections.append("Recent health check-ins (user-reported, not diagnoses):\n" + "\n".join(
            f"- {item['meal'] or 'Unspecified meal'}: {item['digestion']}"
            + (f"; symptoms: {', '.join(item['symptoms'])}" if item['symptoms'] else "")
            + (f"; energy: {item['energy']}" if item.get('energy') is not None else "")
            + (f"; blood sugar status: {item['blood_sugar_status']}" if item.get('blood_sugar_status') else "")
            + (f"; notes: {item['notes']}" if item.get('notes') else "")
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


MEAL_TYPES = ("BREAKFAST", "LUNCH", "DINNER")
REQUIRED_SLOTS = [(day, meal_type) for day in range(7) for meal_type in MEAL_TYPES]
BASKET_CATEGORIES = ("Produce", "Meats & Proteins", "Dairy & Substitutes", "Frozen", "Pantry", "Spices", "Staples", "Oils & Fats", "Snacks/Other")
DEFAULT_BASKET_SIZE = 30
EXEMPT_GROCERY_CATEGORIES = {"pantry", "spices", "staples", "oils & fats"}
# Always allowed in recipes without being on the grocery list.
FREE_GROCERY_ITEMS = {"water", "salt", "pepper", "black pepper", "ice"}
MEAL_BATCH_DAYS = [(0, 1), (2, 3), (4, 5), (6,)]
MAX_MEAL_RETRY_ROUNDS = 2


class _BasketItem(BaseModel):
    name: str
    quantity: str
    category: Literal["Produce", "Meats & Proteins", "Dairy & Substitutes", "Frozen", "Pantry", "Spices", "Staples", "Oils & Fats", "Snacks/Other"]


class _BasketResponse(BaseModel):
    summary: str
    groceries: list[_BasketItem]


class _Ingredient(BaseModel):
    name: str
    quantity: str


class _MealOut(BaseModel):
    day_of_week: int
    meal_type: Literal["BREAKFAST", "LUNCH", "DINNER"]
    title: str
    description: str
    ingredients: list[_Ingredient]
    instructions: list[str]
    prep_time_minutes: int
    cook_time_minutes: int
    servings: int
    estimated_calories: int
    estimated_sugar_grams: float
    estimated_protein_grams: float
    estimated_carbs_grams: float
    estimated_fat_grams: float
    rationale: str


class _MealsResponse(BaseModel):
    summary: str
    meals: list[_MealOut]


def _strict_schema(model: type[BaseModel]) -> dict:
    """JSON schema in the form OpenAI strict structured outputs require: every property required, no extras."""
    schema = model.model_json_schema()

    def fix(node):
        if isinstance(node, list):
            for item in node:
                fix(item)
            return
        if not isinstance(node, dict):
            return
        node.pop("title", None)
        node.pop("default", None)
        properties = node.get("properties")
        if isinstance(properties, dict):
            node["additionalProperties"] = False
            node["required"] = list(properties)
            for sub in properties.values():
                fix(sub)
        for key, value in node.items():
            if key != "properties":
                fix(value)

    fix(schema)
    return schema


def _request_openai_structured(system_prompt: str, user_prompt: str, model: type[BaseModel], max_completion_tokens: int):
    try:
        capture_prompt("gpt-4o", system_prompt, user_prompt)
        response = requests.post(
            "https://api.openai.com/v1/chat/completions",
            headers={"Authorization": f"Bearer {load_openai_api_key()}"},
            json={
                "model": "gpt-4o",
                "messages": [
                    {"role": "system", "content": system_prompt},
                    {"role": "user", "content": user_prompt},
                ],
                "response_format": {
                    "type": "json_schema",
                    "json_schema": {"name": model.__name__.lstrip("_"), "strict": True, "schema": _strict_schema(model)},
                },
                "max_completion_tokens": max_completion_tokens,
                "temperature": 0.7,
            },
            timeout=150,
        )
        response.raise_for_status()
        content = response.json()["choices"][0]["message"].get("content")
        if not content:
            raise PlanGenerationError("OpenAI declined the request. Please try again.")
        return model.model_validate_json(content)
    except PlanGenerationError:
        raise
    except requests.RequestException as exc:
        detail = exc.response.text[:300] if getattr(exc, "response", None) is not None else ""
        logger.warning("OpenAI structured request failed: %s %s", exc, detail)
        raise PlanGenerationError("OpenAI could not complete the request. Please try again.") from exc
    except (KeyError, IndexError, TypeError, ValueError) as exc:
        raise PlanGenerationError("OpenAI returned invalid data. Please try again.") from exc


def _grocery_key(name: str) -> str:
    """Normalized item key where 'Egg' and 'Eggs' count as one grocery item."""
    return " ".join(
        word[:-1] if len(word) > 3 and word.endswith("s") and not word.endswith("ss") else word
        for word in _ingredient_key(name).split()
    )


def _key_in(key: str, keys: set[str]) -> bool:
    return bool(key) and (key in keys or any(len(other) >= 3 and (other in key or key in other) for other in keys))


def _preferences_text(preferences, history_text: str) -> str:
    text = "\n".join([
        f"Primary goal: {preferences.primary_goal}",
        f"Cuisine: {preferences.native_cuisine or 'Any'}",
        f"Staple foods: {preferences.staple_foods or 'Not specified'}",
        f"Typical ingredients: {preferences.typical_ingredients or 'Not specified'}",
        f"Additional notes and dietary restrictions: {preferences.custom_notes or 'None specified'}",
        f"Daily calorie target: {preferences.daily_calories or 2200}",
    ])
    return text + ("\n\n" + history_text if history_text else "")


def persona_setting(persona, preferences, name: str):
    legacy = getattr(preferences, name, None)
    if not isinstance(persona, dict) or name not in persona:
        return legacy
    try:
        validated = PersonaSummary.model_validate({
            "food_preferences": [], "routines": [], "uncertain_hypotheses": [], name: persona[name],
        })
    except ValueError:
        return legacy
    value = getattr(validated, name)
    return value.strip() if isinstance(value, str) else value


def _pantry_keys(pantry_items) -> set[str]:
    return {key for item in pantry_items or [] if (key := _grocery_key(item.name))}


def inventory_budget(groceries, limit):
    counted_keys, excluded_keys = set(), set()
    for item in groceries:
        if item.is_purchased:
            continue
        key = _grocery_key(item.name)
        if not key:
            continue
        category = (item.category or "").strip().casefold()
        (excluded_keys if category in EXEMPT_GROCERY_CATEGORIES else counted_keys).add(key)
    excluded_keys.difference_update(counted_keys)
    return {"excluded_count": len(excluded_keys), "grocery_count": len(counted_keys),
            "total_count": len(counted_keys | excluded_keys), "limit": limit,
            "remaining": max(0, limit - len(counted_keys)) if limit is not None else None}


def generate_grocery_basket(
    preferences,
    history_text: str = "",
    pantry_items: list[PantryItemDto] | None = None,
    persona=None,
    manual_items: list[GroceryItemDto] | None = None,
) -> tuple[str, list[GroceryItemDto]]:
    """Stage 1: a budgeted, health-conscious, cuisine-biased grocery list for the week."""
    target = persona_setting(persona, preferences, "max_grocery_items") or DEFAULT_BASKET_SIZE
    pantry_keys = _pantry_keys(pantry_items)
    load_openai_api_key()
    pantry = [{"name": item.name, "quantity": item.quantity, "category": item.category} for item in pantry_items or []]
    manual_for_prompt = [
        {"name": item.name, "quantity": item.quantity, "category": item.category}
        for item in manual_items or []
        if not getattr(item, "is_purchased", False)
    ]
    manual_section = (
        f"\nManually added items already on this grocery list (keep these in mind as ingredients available for the week, "
        f"and do not duplicate them): {json.dumps(manual_for_prompt)}"
        if manual_for_prompt else ""
    )
    prompt = f"""Build a grocery list for one person's week of meals (breakfast, lunch and dinner for 7 days).
Suggest grocery items, ordered from most to least important. Only categories other than Pantry, Spices, Staples,
and Oils & Fats count toward the limit of {target} distinct items; items in those four categories are exempt.
Treat spices, rice and other staples, oils and ghee already in the pantry as lasting ingredients to use, not
items to replenish automatically. Classify new spices as Spices, rice and dry staples as Staples, and oils and
ghee as Oils & Fats. Choose versatile
ingredients that combine into many different meals so a small list covers the whole week, and give weekly quantities.
Follow the current persona for food preferences and routines, support the user's goals, never
include listed allergens, and avoid ingredients plausibly linked to reported symptoms. Do not include salt, pepper or
water, and leave out anything the user already has in their pantry.
Pantry stock: {json.dumps(pantry)}{manual_section}

Legacy saved food details and history (context only when a current persona is available):
{_preferences_text(preferences, history_text)}

Current persona (supersedes conflicting legacy food details and older history; active allergies always override it):
{json.dumps(persona or {})}

Categories: {', '.join(BASKET_CATEGORIES)}. The summary is one sentence about the week's approach."""
    result = _request_openai_structured(
        "You are a careful, budget-minded nutrition planner.", prompt, _BasketResponse, max_completion_tokens=4000,
    )
    if not result.groceries:
        raise PlanGenerationError("OpenAI returned an empty grocery list. Please try again.")

    seen, items, counted_keys = set(), [], set()
    for manual in manual_items or []:
        key = _grocery_key(manual.name)
        if not key:
            continue
        seen.add(key)
        if not getattr(manual, "is_purchased", False):
            category = (manual.category or "").strip().casefold()
            if category not in EXEMPT_GROCERY_CATEGORIES:
                counted_keys.add(key)

    for item in result.groceries:
        key = _grocery_key(item.name)
        if not key or key in seen or key in FREE_GROCERY_ITEMS or _key_in(key, pantry_keys):
            continue
        category = (item.category or "").strip().casefold()
        if category not in EXEMPT_GROCERY_CATEGORIES and len(counted_keys) >= target:
            continue
        seen.add(key)
        items.append(GroceryItemDto(name=item.name.strip(), quantity=item.quantity.strip(), category=item.category))
        if category not in EXEMPT_GROCERY_CATEGORIES:
            counted_keys.add(key)
    if not items and not manual_items:
        raise PlanGenerationError("OpenAI returned an empty grocery list. Please try again.")
    return result.summary or "Grocery list for the week", items


def generate_persona(preferences, history_text: str, feedback: list[str]) -> PersonaSummary:
    prompt = f"""Summarize food preferences and routines from this user's data. List uncertain observations only
as explicitly uncertain hypotheses. Never infer or state medical diagnoses or allergies as facts. Do not prescribe.
Treat the saved food details as the initial persona. Persona notes are newest first; newer explicit notes
supersede conflicting older notes, previous generated persona, and saved food details. Use the previous generated
persona as a baseline for details not changed by newer notes. Preserve active allergies as separate authoritative records.
Derive max_grocery_items (integer 5 to 200 or null) and venue_search_area (city or ZIP, at most 255 characters,
or null) from those same sources. Preserve saved settings unless newer notes change or clear them. Use null when
no setting is specified or the user clears it. Do not invent a location or change allergy records.
Saved food details: {_preferences_text(preferences, history_text)}
Grocery list size limit: {getattr(preferences, 'max_grocery_items', None) or 'not specified'}
Eating-out search area: {getattr(preferences, 'venue_search_area', '') or 'not specified'}
User persona notes, newest first: {json.dumps(feedback)}"""
    return _request_openai_structured("You summarize food preferences, not medical diagnoses.", prompt, PersonaSummary, 1500)


def generate_meal_idea(preferences, pantry_items, history_text: str, request: MealIdeaRequest, persona=None) -> MealIdeaDto:
    inventory = { _ingredient_key(item.name): item.name for item in pantry_items if _ingredient_key(item.name) }
    allowed = set(inventory) | {"water", "salt", "pepper", "black pepper"}
    user_req = (request.request or "").strip()
    req_directive = ""
    if user_req:
        req_directive = (
            f"\nThe user provided an explicit request: \"{user_req}\". You MUST prioritize and satisfy this request "
            f"(such as desired dish, flavor, texture, preparation style, craving, or specific ingredients to use) using only the available pantry ingredients. "
            f"The user request supersedes conflicting persona food preferences and routines. "
            f"If the request asks for ingredients not in the pantry, create the closest possible meal fitting the request using only available pantry ingredients and explain in the rationale. "
            f"In the rationale, clearly explain how the meal satisfies the user's request."
        )
    prompt = f"""Create exactly one {request.meal_type} meal{f' satisfying the user request ({user_req})' if user_req else ''}. Use only these pantry ingredients and water, salt,
pepper or black pepper. Every ingredient name must exactly match a pantry name or one of those basics. Do not invent
ingredients or claim allergy safety is verified. Provide quantities, instructions, estimated nutrition and rationale.
Pantry: {json.dumps([{'name': item.name, 'quantity': item.quantity} for item in pantry_items])}
Active allergies are authoritative over the persona and optional request. The user request supersedes conflicting persona food preferences and routines. The current persona supersedes
conflicting legacy food details and older history; use those details only as context when a persona is available:
{_preferences_text(preferences, history_text)}
Current persona: {json.dumps(persona or {})}
Optional request: {user_req or 'none'}{req_directive}"""
    for _ in range(2):
        result = _request_openai_structured("You are a careful meal planner. Prioritize and satisfy user requests while strictly respecting the provided inventory and allergies.", prompt, MealIdeaDto, 2000)
        if (result.meal_type == request.meal_type and result.ingredients and result.instructions
                and all(_ingredient_key(ingredient.name) in allowed for ingredient in result.ingredients)):
            return result
        prompt += "\nThe previous result used unavailable ingredients or an incorrect meal type. Use exact pantry names only and honor the user request."
    raise PlanGenerationError("Could not generate an idea using only the available pantry ingredients. Please try again.")


def _meal_batch_prompt(slots, grocery_text: str, extras: list[str], preferences_text: str, rejected: dict) -> str:
    rejection_notes = ""
    if rejected:
        rejection_notes = "\nPrevious attempts for these slots were rejected for using ingredients that are not on the list:\n" + \
            json.dumps({f"{day}:{meal_type}": names for (day, meal_type), names in rejected.items()})
    return f"""Step 2 of 2: write recipes for these meal slots using ONLY the grocery list below.
Slots (day_of_week, meal_type); day_of_week 0 is Saturday through 6 Friday: {json.dumps(slots)}

Grocery list (name | weekly quantity):
{grocery_text}
Always available without being on the list: {json.dumps(extras)}

Rules:
- Every ingredient name must be copied exactly from the grocery list or the always-available items. Never use any other ingredient.
- The whole week (21 meals) shares this list, so reuse items across meals and keep per-meal quantities modest enough
  that the weekly quantities are not exceeded.
- Follow the current persona for food preferences and routines, never use listed allergens, and avoid ingredients
    linked to reported symptoms. Make no medical claims.
- Give each meal a distinct dish name, at most 5 short instruction steps, and per-serving nutrition estimates.
{rejection_notes}

Current persona supersedes conflicting legacy food details and older history; active allergies always override it.
Legacy food details and history:
{preferences_text}"""


def _validated_meal(raw: _MealOut, allowed: set[str]) -> tuple[PlannedMealDto | None, list[str]]:
    unmatched = [item.name for item in raw.ingredients if not _key_in(_grocery_key(item.name), allowed)]
    if unmatched or not raw.instructions or not raw.ingredients:
        return None, unmatched
    return PlannedMealDto(
        day_of_week=raw.day_of_week, meal_type=raw.meal_type, title=raw.title, description=raw.description,
        ingredients=[f"{item.quantity} {item.name}".strip() for item in raw.ingredients],
        instructions=raw.instructions, prep_time_minutes=raw.prep_time_minutes, cook_time_minutes=raw.cook_time_minutes,
        servings=raw.servings, estimated_calories=raw.estimated_calories,
        estimated_sugar_grams=raw.estimated_sugar_grams, estimated_protein_grams=raw.estimated_protein_grams,
        estimated_carbs_grams=raw.estimated_carbs_grams, estimated_fat_grams=raw.estimated_fat_grams,
        rationale=raw.rationale,
    ), []


def plan_meals_from_groceries(
    preferences, groceries: list[GroceryItemDto], history_text: str = "", pantry_items: list[PantryItemDto] | None = None,
    persona=None,
) -> tuple[str, list[PlannedMealDto]]:
    """Stage 2: 21 recipes built only from the user's current (possibly edited) grocery list."""
    load_openai_api_key()
    if not groceries:
        raise PlanGenerationError("Add items to your grocery list before planning meals.")
    allowed = {_grocery_key(item.name) for item in groceries} | FREE_GROCERY_ITEMS | _pantry_keys(pantry_items)
    allowed.discard("")
    grocery_text = "\n".join(f"{item.name} | {item.quantity}" for item in groceries)
    extras = sorted(FREE_GROCERY_ITEMS) + [item.name for item in pantry_items or []]
    preferences_text = _preferences_text(preferences, history_text) + "\nCurrent persona: " + json.dumps(persona or {})

    def run(slot_groups: list[list[tuple[int, str]]], rejected: dict) -> list[_MealsResponse | None]:
        def one(slots):
            prompt = _meal_batch_prompt(slots, grocery_text, extras, preferences_text, {s: rejected[s] for s in slots if s in rejected})
            try:
                return _request_openai_structured(
                    "You are a careful chef and nutrition planner.", prompt, _MealsResponse, max_completion_tokens=9000,
                )
            except PlanGenerationError as exc:
                logger.warning("Meal batch failed: %s", exc)
                return None
        with ThreadPoolExecutor(max_workers=4) as pool:
            futures = [pool.submit(copy_context().run, one, slots) for slots in slot_groups]
            return [future.result() for future in futures]

    valid: dict[tuple[int, str], PlannedMealDto] = {}
    rejected: dict[tuple[int, str], list[str]] = {}
    summary = ""
    groups = [[s for s in REQUIRED_SLOTS if s[0] in days] for days in MEAL_BATCH_DAYS]
    for round_number in range(MAX_MEAL_RETRY_ROUNDS + 1):
        if round_number:
            missing = [slot for slot in REQUIRED_SLOTS if slot not in valid]
            if not missing:
                break
            groups = [missing]
        for slots, response in zip(groups, run(groups, rejected)):
            if not response:
                continue
            summary = summary or response.summary
            for raw in response.meals:
                slot = (raw.day_of_week, raw.meal_type)
                if slot not in slots or slot in valid:
                    continue
                meal, unmatched = _validated_meal(raw, allowed)
                if meal:
                    valid[slot] = meal
                elif unmatched:
                    rejected[slot] = unmatched

    if not valid:
        raise PlanGenerationError("Could not plan meals from this grocery list. Add a few more items and try again.")
    # Repeating a planned meal keeps the plan within the list when the model could not cover a slot.
    for slot in REQUIRED_SLOTS:
        if slot not in valid:
            donors = [meal for key, meal in valid.items() if key[1] == slot[1]] or list(valid.values())
            valid[slot] = donors[slot[0] % len(donors)].model_copy(update={"day_of_week": slot[0], "meal_type": slot[1]})
    return summary or "Meals planned from your grocery list", [valid[slot] for slot in REQUIRED_SLOTS]
