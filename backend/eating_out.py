import json
import os

import requests

from config import settings
from plan_generation import PlanGenerationError, _request_openai_json
from schemas import EatingOutVenueDto


PLACES_TEXT_SEARCH_URL = "https://places.googleapis.com/v1/places:searchText"
PLACES_FIELD_MASK = ",".join([
    "places.id",
    "places.displayName",
    "places.formattedAddress",
    "places.primaryTypeDisplayName",
    "places.types",
    "places.googleMapsUri",
    "places.websiteUri",
    "places.priceLevel",
])
PRICE_LEVELS = {
    "PRICE_LEVEL_FREE": "Free",
    "PRICE_LEVEL_INEXPENSIVE": "Inexpensive",
    "PRICE_LEVEL_MODERATE": "Moderate",
    "PRICE_LEVEL_EXPENSIVE": "Expensive",
    "PRICE_LEVEL_VERY_EXPENSIVE": "Very expensive",
}


class PlacesSearchError(Exception):
    pass


def load_places_api_key() -> str:
    key = os.getenv("GOOGLE_PLACES_API_KEY", "").strip()
    if key:
        return key
    if settings.ENV == "development":
        raise PlacesSearchError(
            "Restaurant search is not configured in this development environment. "
            "Set GOOGLE_PLACES_API_KEY in the backend environment."
        )
    if not settings.GOOGLE_PLACES_SECRET_VERSION:
        raise PlacesSearchError("Restaurant search is not configured on the server.")
    try:
        from google.cloud import secretmanager

        secret = secretmanager.SecretManagerServiceClient().access_secret_version(
            request={"name": settings.GOOGLE_PLACES_SECRET_VERSION}
        )
        key = secret.payload.data.decode("utf-8").strip()
    except Exception as exc:
        raise PlacesSearchError("Restaurant search is unavailable on the server.") from exc
    if not key:
        raise PlacesSearchError("Restaurant search is not configured on the server.")
    return key


def search_places(meal_title: str, meal_description: str, search_area: str, limit: int) -> list[dict]:
    query = f"restaurants serving food similar to {meal_title} {meal_description} in {search_area}".strip()
    try:
        response = requests.post(
            PLACES_TEXT_SEARCH_URL,
            headers={
                "X-Goog-Api-Key": load_places_api_key(),
                "X-Goog-FieldMask": PLACES_FIELD_MASK,
                "Content-Type": "application/json",
            },
            json={"textQuery": query, "pageSize": limit},
            timeout=15,
        )
        response.raise_for_status()
        places = response.json().get("places", [])
    except PlacesSearchError:
        raise
    except (requests.RequestException, ValueError, TypeError) as exc:
        raise PlacesSearchError("Nearby restaurant search failed. Please try again.") from exc

    return [place for place in places if isinstance(place, dict) and place.get("id")][:limit]


def make_order_ideas(meal, preferences, allergies: list[str], places: list[dict], persona=None) -> list[EatingOutVenueDto]:
    if not places:
        return []
    venue_context = []
    for place in places:
        display_name = place.get("displayName") or {}
        type_name = place.get("primaryTypeDisplayName") or {}
        venue_context.append({
            "place_id": place["id"],
            "name": display_name.get("text", "Nearby restaurant"),
            "venue_type": type_name.get("text") or next(iter(place.get("types", [])), "restaurant"),
            "price_level": PRICE_LEVELS.get(place.get("priceLevel")),
        })

    result = _request_openai_json(
        "You suggest general eating-out order ideas. Do not claim a restaurant serves a dish, "
        "that a menu item is available, or quote a price. Return valid JSON only.",
        f"For the planned meal below, give one concise order idea suited to each venue's type. "
        f"Ideas must be framed as suggestions to look for or ask about, not verified menu items. "
        f"Active allergies override all preferences. A current persona supersedes conflicting legacy food details.\n"
        f"Planned meal: {meal.title}. {meal.description}\n"
        f"Legacy goal: {preferences.primary_goal}; cuisine: {preferences.native_cuisine or 'any'}.\n"
        f"Current persona: {json.dumps(persona or {})}\n"
        f"Allergies to avoid: {allergies}\n"
        f"Venues: {venue_context}\n"
        'Return {"suggestions":[{"place_id":"...","order_idea":"...","rationale":"..."}]} '
        "with exactly one entry for each place_id.",
        max_completion_tokens=2500,
    )
    suggestions = {
        item.get("place_id"): item
        for item in result.get("suggestions", [])
        if isinstance(item, dict) and item.get("place_id")
    }

    venues = []
    for place, context in zip(places, venue_context):
        suggestion = suggestions.get(place["id"])
        if not suggestion or not suggestion.get("order_idea"):
            raise PlanGenerationError("Could not create an order idea for nearby venues.")
        venues.append(EatingOutVenueDto(
            place_id=place["id"],
            name=context["name"],
            address=place.get("formattedAddress", ""),
            venue_type=context["venue_type"],
            google_maps_url=place.get("googleMapsUri", ""),
            website_url=place.get("websiteUri", ""),
            price_level=context["price_level"],
            order_idea=suggestion["order_idea"],
            rationale=suggestion.get("rationale", ""),
        ))
    return venues
