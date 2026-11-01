from typing import List, Optional
from pydantic import BaseModel, Field

class TokenVerificationRequest(BaseModel):
    id_token: str

class UserResponse(BaseModel):
    id: int
    email: str
    display_name: str
    photo_url: Optional[str] = None

    class Config:
        from_attributes = True

class UserPreferencesDto(BaseModel):
    primary_goal: str = "Low Sugar Diet"
    native_cuisine: str = ""
    staple_foods: str = ""
    breakfast_preferences: str = ""
    typical_ingredients: str = ""
    preferred_recipe_sources: str = ""
    custom_notes: str = ""
    daily_calories: Optional[int] = 2200
    venue_search_area: str = ""
    updated_at: Optional[int] = None

    class Config:
        from_attributes = True

class PlannedMealDto(BaseModel):
    id: Optional[int] = None
    day_of_week: int
    meal_type: str
    title: str
    description: str = ""
    ingredients: List[str] = Field(default_factory=list)
    instructions: List[str] = Field(default_factory=list)
    prep_time_minutes: Optional[int] = None
    cook_time_minutes: Optional[int] = None
    servings: Optional[int] = 1
    estimated_calories: Optional[int] = None
    estimated_sugar_grams: Optional[float] = None
    estimated_protein_grams: Optional[float] = None
    estimated_carbs_grams: Optional[float] = None
    estimated_fat_grams: Optional[float] = None
    rationale: str = ""
    is_completed: bool = False
    adjustment_feedback: Optional[str] = None

    class Config:
        from_attributes = True

class GroceryItemDto(BaseModel):
    id: Optional[int] = None
    name: str
    quantity: str = ""
    category: str = "Pantry"
    is_purchased: bool = False

    class Config:
        from_attributes = True

class WeeklyPlanDto(BaseModel):
    id: Optional[int] = None
    week_start_date: int
    summary: str = ""
    is_active: bool = True
    meals: List[PlannedMealDto] = Field(default_factory=list)
    groceries: List[GroceryItemDto] = Field(default_factory=list)

    class Config:
        from_attributes = True

class MealCompletionRequest(BaseModel):
    is_completed: bool
    adjustment_feedback: Optional[str] = None

class PlannedMealCompletionRequest(BaseModel):
    is_completed: bool
    adjustment_feedback: Optional[str] = None

class MealCustomizeRequest(BaseModel):
    title: str
    description: str
    ingredients: List[str]
    instructions: List[str]
    prep_time_minutes: Optional[int] = None
    cook_time_minutes: Optional[int] = None
    servings: Optional[int] = 1
    estimated_calories: Optional[int] = None
    estimated_sugar_grams: Optional[float] = None
    estimated_protein_grams: Optional[float] = None
    estimated_carbs_grams: Optional[float] = None
    estimated_fat_grams: Optional[float] = None
    rationale: str = ""
    adjustment_feedback: Optional[str] = None

class GroceryItemCreate(BaseModel):
    name: str
    quantity: str = ""
    category: str = "Pantry"

class GroceryItemUpdate(BaseModel):
    name: Optional[str] = None
    quantity: Optional[str] = None
    category: Optional[str] = None
    is_purchased: Optional[bool] = None

class CurrentGroceryUpdate(BaseModel):
    name: str
    category: str = "Pantry"
    quantity: Optional[str] = None
    is_purchased: Optional[bool] = None

class MealLogCreate(BaseModel):
    title: str
    description: str = ""
    source: str = "COOKED"
    meal_type: Optional[str] = None
    restaurant_name: Optional[str] = None
    timestamp: Optional[int] = None
    ingredients: List[str] = Field(default_factory=list)
    adjustments: Optional[str] = None
    calories: Optional[int] = None
    sugar_grams: Optional[float] = None

class MealLogDto(MealLogCreate):
    id: int

    class Config:
        from_attributes = True

class HealthLogCreate(BaseModel):
    meal_log_id: Optional[int] = None
    meal_title: Optional[str] = None
    timestamp: Optional[int] = None
    energy_level: int = 3
    digestion_status: str = "Normal"
    blood_sugar_status: Optional[str] = None
    blood_sugar_value: Optional[float] = None
    weight: Optional[float] = None
    symptoms: List[str] = Field(default_factory=list)
    feedback_notes: str = ""

class HealthLogDto(HealthLogCreate):
    id: int

    class Config:
        from_attributes = True

class AllergyCreate(BaseModel):
    allergen: str
    severity: str = "SUSPECTED"
    detected_reason: str = ""
    is_active: bool = True

class AllergyUpdate(BaseModel):
    severity: Optional[str] = None
    detected_reason: Optional[str] = None
    is_active: Optional[bool] = None

class AllergyDto(AllergyCreate):
    id: int
    detected_timestamp: int

    class Config:
        from_attributes = True

class PlanGenerationRequest(BaseModel):
    force_regenerate: bool = False
    week_start_date: Optional[int] = None

class MealFeedbackRequest(BaseModel):
    feedback: str

class AllergyCorrelationEvent(BaseModel):
    meal_title: str
    ingredients: List[str] = Field(default_factory=list)
    adjustments: Optional[str] = None
    symptoms: List[str] = Field(default_factory=list)
    digestion_status: str = "Normal"
    blood_sugar_status: Optional[str] = None
    notes: str = ""

class AllergyAnalysisRequest(BaseModel):
    events: List[AllergyCorrelationEvent] = Field(default_factory=list)

class PantryItemCreate(BaseModel):
    name: str = Field(min_length=1, max_length=255)
    quantity: str = Field(default="", max_length=100)
    category: str = Field(default="Pantry", max_length=100)
    notes: str = Field(default="", max_length=1000)

class PantryItemUpdate(BaseModel):
    name: Optional[str] = Field(default=None, min_length=1, max_length=255)
    quantity: Optional[str] = Field(default=None, max_length=100)
    category: Optional[str] = Field(default=None, max_length=100)
    notes: Optional[str] = Field(default=None, max_length=1000)

class PantryItemDto(PantryItemCreate):
    id: int
    created_at: int

    class Config:
        from_attributes = True

class RecipeSuggestionRequest(BaseModel):
    count: int = Field(default=5, ge=1, le=10)
    max_additional_ingredients: int = Field(default=5, ge=0, le=20)
    meal_type: Optional[str] = None

class RecipeIngredientDto(BaseModel):
    name: str
    quantity: str = ""

class RecipeSuggestionDto(BaseModel):
    title: str
    description: str = ""
    meal_type: str = "OTHER"
    prep_time_minutes: Optional[int] = None
    cook_time_minutes: Optional[int] = None
    servings: int = 1
    ingredients_available: List[RecipeIngredientDto] = Field(default_factory=list)
    ingredients_to_get: List[RecipeIngredientDto] = Field(default_factory=list)
    instructions: List[str] = Field(default_factory=list)
    rationale: str = ""

class RecipeSuggestionResponse(BaseModel):
    recipes: List[RecipeSuggestionDto] = Field(default_factory=list)

class EatingOutRequest(BaseModel):
    limit: int = Field(default=5, ge=1, le=10)

class EatingOutVenueDto(BaseModel):
    place_id: str
    name: str
    address: str = ""
    venue_type: str = ""
    google_maps_url: str = ""
    website_url: str = ""
    price_level: Optional[str] = None
    order_idea: str
    rationale: str = ""
    order_idea_notice: str = "Suggested idea only; menu availability and prices are not verified."

class EatingOutResponse(BaseModel):
    search_area: str
    venues: List[EatingOutVenueDto] = Field(default_factory=list)

class EatingOutRequest(BaseModel):
    limit: int = Field(default=5, ge=1, le=10)

class EatingOutVenueDto(BaseModel):
    place_id: str
    name: str
    address: str = ""
    venue_type: str = ""
    google_maps_url: str = ""
    website_url: str = ""
    price_level: Optional[str] = None
    order_idea: str
    rationale: str = ""
    order_idea_notice: str = "Suggested idea only; menu availability and prices are not verified."

class EatingOutResponse(BaseModel):
    search_area: str
    venues: List[EatingOutVenueDto] = Field(default_factory=list)
