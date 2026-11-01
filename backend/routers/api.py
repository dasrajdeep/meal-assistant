from fastapi import APIRouter, Depends, HTTPException
import time
from sqlalchemy.orm import Session
from database import get_db
from models import (
    AllergyIntoleranceRecord, HealthLogRecord, MealLogRecord, User, UserPreference,
    WeeklyPlanRecord, PlannedMealRecord, GroceryItemRecord, PantryItemRecord
)
from schemas import (
    TokenVerificationRequest, UserResponse, UserPreferencesDto,
    WeeklyPlanDto, PlannedMealDto, GroceryItemDto,
    MealCompletionRequest, MealCustomizeRequest, PlanGenerationRequest,
    GroceryItemCreate, GroceryItemUpdate, CurrentGroceryUpdate, MealLogCreate, MealLogDto,
    HealthLogCreate, HealthLogDto, AllergyCreate, AllergyUpdate, AllergyDto,
    MealFeedbackRequest, AllergyAnalysisRequest, PlannedMealCompletionRequest,
    PantryItemCreate, PantryItemUpdate, PantryItemDto,
    RecipeSuggestionRequest, RecipeSuggestionResponse, EatingOutRequest, EatingOutResponse
)
from auth import get_current_user, verify_google_id_token, get_or_create_user
from plan_generation import (
    PlanGenerationError, analyze_allergy_feedback, build_history_context, customize_meal,
    current_week_start_timestamp, generate_weekly_plan, suggest_recipes
)
from eating_out import PlacesSearchError, make_order_ideas, search_places

router = APIRouter(prefix="/api", tags=["API"])


def _planned_meal_log(user: User, meal: PlannedMealRecord, adjustments: str | None) -> MealLogRecord:
    return MealLogRecord(
        user_id=user.id,
        title=meal.title,
        description=meal.description,
        source="PLANNED",
        meal_type=meal.meal_type,
        ingredients=meal.ingredients,
        adjustments=adjustments,
        calories=meal.estimated_calories,
        sugar_grams=meal.estimated_sugar_grams,
    )


def _apply_meal_completion(db: Session, user: User, meal: PlannedMealRecord, is_completed: bool, feedback: str | None):
    was_completed = meal.is_completed
    meal.is_completed = is_completed
    if feedback is not None:
        meal.adjustment_feedback = feedback
    if is_completed and not was_completed:
        db.add(_planned_meal_log(user, meal, meal.adjustment_feedback))
    elif was_completed and not is_completed:
        # Logs carry no link to the planned meal, so match the newest one by title.
        log = db.query(MealLogRecord).filter(
            MealLogRecord.user_id == user.id,
            MealLogRecord.source == "PLANNED",
            MealLogRecord.title == meal.title,
        ).order_by(MealLogRecord.timestamp.desc()).first()
        if log:
            db.delete(log)


def backfill_completed_meal_logs(db: Session, user: User) -> None:
    completed = db.query(PlannedMealRecord).join(WeeklyPlanRecord).filter(
        WeeklyPlanRecord.user_id == user.id,
        PlannedMealRecord.is_completed.is_(True),
    ).all()
    if not completed:
        return
    planned_logs = db.query(MealLogRecord).filter(
        MealLogRecord.user_id == user.id, MealLogRecord.source == "PLANNED"
    ).all()
    logged = {log.title for log in planned_logs}
    meal_types = {meal.title: meal.meal_type for meal in completed}
    changed = False
    for log in planned_logs:
        if log.meal_type is None and log.title in meal_types:
            log.meal_type = meal_types[log.title]
            changed = True
    for meal in completed:
        if meal.title not in logged:
            db.add(_planned_meal_log(user, meal, meal.adjustment_feedback))
            logged.add(meal.title)
            changed = True
    if changed:
        db.commit()


def _load_history(db: Session, user: User) -> dict:
    backfill_completed_meal_logs(db, user)
    eaten = db.query(MealLogRecord).filter(MealLogRecord.user_id == user.id).order_by(
        MealLogRecord.timestamp.desc()).limit(30).all()
    feedback = db.query(PlannedMealRecord).join(WeeklyPlanRecord).filter(
        WeeklyPlanRecord.user_id == user.id,
        PlannedMealRecord.adjustment_feedback.isnot(None),
        PlannedMealRecord.adjustment_feedback != "",
    ).order_by(PlannedMealRecord.id.desc()).limit(20).all()
    allergies = db.query(AllergyIntoleranceRecord).filter(
        AllergyIntoleranceRecord.user_id == user.id,
        AllergyIntoleranceRecord.is_active.is_(True),
    ).all()
    health = db.query(HealthLogRecord).filter(HealthLogRecord.user_id == user.id).order_by(
        HealthLogRecord.timestamp.desc()).limit(30).all()
    return {
        "eaten": [
            {"title": m.title, "source": m.source, "adjustments": m.adjustments, "ingredients": m.ingredients}
            for m in eaten
        ],
        "feedback": [{"title": m.title, "feedback": m.adjustment_feedback} for m in feedback],
        "allergies": [{"allergen": a.allergen, "severity": a.severity} for a in allergies],
        "symptoms": [
            {"meal": h.meal_title, "digestion": h.digestion_status, "symptoms": h.symptoms or []}
            for h in health
            if h.symptoms or h.digestion_status not in ("Normal", "Great")
        ][:10],
    }


def _save_plan(db: Session, user: User, plan_dto: WeeklyPlanDto) -> WeeklyPlanDto:
    db.query(WeeklyPlanRecord).filter(
        WeeklyPlanRecord.user_id == user.id
    ).update({"is_active": False})

    plan = WeeklyPlanRecord(
        user_id=user.id,
        week_start_date=plan_dto.week_start_date,
        summary=plan_dto.summary,
        is_active=True,
    )
    db.add(plan)
    db.flush()

    db.add_all([
        PlannedMealRecord(
            weekly_plan_id=plan.id,
            day_of_week=meal.day_of_week,
            meal_type=meal.meal_type.upper(),
            title=meal.title,
            description=meal.description,
            ingredients=meal.ingredients,
            instructions=meal.instructions,
            prep_time_minutes=meal.prep_time_minutes,
            cook_time_minutes=meal.cook_time_minutes,
            servings=meal.servings,
            estimated_calories=meal.estimated_calories,
            estimated_sugar_grams=meal.estimated_sugar_grams,
            estimated_protein_grams=meal.estimated_protein_grams,
            estimated_carbs_grams=meal.estimated_carbs_grams,
            estimated_fat_grams=meal.estimated_fat_grams,
            rationale=meal.rationale,
            is_completed=meal.is_completed,
            adjustment_feedback=meal.adjustment_feedback,
        )
        for meal in plan_dto.meals
    ])
    db.add_all([
        GroceryItemRecord(
            weekly_plan_id=plan.id,
            name=item.name,
            quantity=item.quantity,
            category=item.category,
            is_purchased=item.is_purchased,
        )
        for item in plan_dto.groceries
    ])
    db.commit()
    db.refresh(plan)

    return WeeklyPlanDto(
        id=plan.id,
        week_start_date=plan.week_start_date,
        summary=plan.summary,
        is_active=plan.is_active,
        meals=[PlannedMealDto.model_validate(meal) for meal in plan.meals],
        groceries=[GroceryItemDto.model_validate(item) for item in plan.groceries],
    )

@router.post("/auth/verify", response_model=UserResponse)
def verify_auth_token(req: TokenVerificationRequest, db: Session = Depends(get_db)):
    idinfo = verify_google_id_token(req.id_token)
    user = get_or_create_user(db, idinfo)
    return user

@router.get("/user/preferences", response_model=UserPreferencesDto)
def get_user_preferences(
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    pref = db.query(UserPreference).filter(UserPreference.user_id == user.id).first()
    if not pref:
        pref = UserPreference(user_id=user.id)
        db.add(pref)
        db.commit()
        db.refresh(pref)
    return pref

@router.put("/user/preferences", response_model=UserPreferencesDto)
def update_user_preferences(
    pref_dto: UserPreferencesDto,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    pref = db.query(UserPreference).filter(UserPreference.user_id == user.id).first()
    if not pref:
        pref = UserPreference(user_id=user.id)
        db.add(pref)

    pref.primary_goal = pref_dto.primary_goal
    pref.native_cuisine = pref_dto.native_cuisine
    pref.staple_foods = pref_dto.staple_foods
    pref.breakfast_preferences = pref_dto.breakfast_preferences
    incoming_timestamp = pref_dto.updated_at or int(time.time() * 1000)

    # Timestamp consistency: only overwrite if incoming timestamp is newer or equal
    if pref.updated_at and incoming_timestamp < pref.updated_at:
        return pref

    pref.primary_goal = pref_dto.primary_goal
    pref.native_cuisine = pref_dto.native_cuisine
    pref.staple_foods = pref_dto.staple_foods
    pref.breakfast_preferences = pref_dto.breakfast_preferences
    pref.typical_ingredients = pref_dto.typical_ingredients
    pref.preferred_recipe_sources = pref_dto.preferred_recipe_sources
    pref.custom_notes = pref_dto.custom_notes
    pref.daily_calories = pref_dto.daily_calories
    pref.venue_search_area = pref_dto.venue_search_area.strip()
    pref.updated_at = incoming_timestamp

    db.commit()
    db.refresh(pref)
    return pref


@router.get("/pantry", response_model=list[PantryItemDto])
def list_pantry(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    return db.query(PantryItemRecord).filter(
        PantryItemRecord.user_id == user.id
    ).order_by(PantryItemRecord.category.asc(), PantryItemRecord.name.asc()).all()


@router.post("/pantry", response_model=PantryItemDto, status_code=201)
def add_pantry_item(
    item: PantryItemCreate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    existing = db.query(PantryItemRecord).filter(
        PantryItemRecord.user_id == user.id,
        PantryItemRecord.name.ilike(item.name.strip()),
    ).first()
    if existing:
        existing.quantity = item.quantity
        existing.category = item.category
        existing.notes = item.notes
        db.commit()
        db.refresh(existing)
        return PantryItemDto.model_validate(existing)

    record = PantryItemRecord(user_id=user.id, **item.model_dump())
    record.name = item.name.strip()
    db.add(record)
    db.commit()
    db.refresh(record)
    return PantryItemDto.model_validate(record)


@router.patch("/pantry/{item_id}", response_model=PantryItemDto)
def update_pantry_item(
    item_id: int,
    update: PantryItemUpdate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    record = db.query(PantryItemRecord).filter(
        PantryItemRecord.id == item_id,
        PantryItemRecord.user_id == user.id,
    ).first()
    if not record:
        raise HTTPException(status_code=404, detail="Pantry item not found")
    for field, value in update.model_dump(exclude_unset=True).items():
        setattr(record, field, value.strip() if field == "name" and value is not None else value)
    db.commit()
    db.refresh(record)
    return PantryItemDto.model_validate(record)


@router.delete("/pantry/{item_id}")
def delete_pantry_item(
    item_id: int,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    record = db.query(PantryItemRecord).filter(
        PantryItemRecord.id == item_id,
        PantryItemRecord.user_id == user.id,
    ).first()
    if not record:
        raise HTTPException(status_code=404, detail="Pantry item not found")
    db.delete(record)
    db.commit()
    return {"status": "success"}


@router.post("/recipes/suggest", response_model=RecipeSuggestionResponse)
def suggest_user_recipes(
    request: RecipeSuggestionRequest,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    pantry = db.query(PantryItemRecord).filter(
        PantryItemRecord.user_id == user.id
    ).order_by(PantryItemRecord.name.asc()).all()
    if not pantry:
        raise HTTPException(status_code=400, detail="Add ingredients to your pantry before requesting recipe suggestions.")
    preferences = db.query(UserPreference).filter(UserPreference.user_id == user.id).first()
    if not preferences:
        preferences = UserPreference(user_id=user.id)
    allergies = [item.allergen for item in db.query(AllergyIntoleranceRecord).filter(
        AllergyIntoleranceRecord.user_id == user.id,
        AllergyIntoleranceRecord.is_active.is_(True),
    ).all()]
    try:
        recipes = suggest_recipes(
            preferences,
            [PantryItemDto.model_validate(item) for item in pantry],
            allergies,
            request,
        )
    except PlanGenerationError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    return RecipeSuggestionResponse(recipes=recipes)

@router.get("/plans/current", response_model=WeeklyPlanDto)
def get_current_weekly_plan(
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    plan = db.query(WeeklyPlanRecord).filter(
        WeeklyPlanRecord.user_id == user.id,
        WeeklyPlanRecord.is_active == True
    ).order_by(WeeklyPlanRecord.week_start_date.desc()).first()

    if not plan:
        raise HTTPException(status_code=404, detail="No active plan found for user")

    meals_dto = [PlannedMealDto.model_validate(m) for m in plan.meals]
    groceries_dto = [GroceryItemDto.model_validate(g) for g in plan.groceries]

    return WeeklyPlanDto(
        id=plan.id,
        week_start_date=plan.week_start_date,
        summary=plan.summary,
        is_active=plan.is_active,
        meals=meals_dto,
        groceries=groceries_dto
    )


@router.post("/plans/generate", response_model=WeeklyPlanDto)
def generate_current_weekly_plan(
    request: PlanGenerationRequest = PlanGenerationRequest(),
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    week_start = current_week_start_timestamp()
    if request.week_start_date is not None:
        # Clients send their local Saturday midnight so a new week is judged in the user's time zone.
        if abs(request.week_start_date - int(time.time() * 1000)) > 8 * 86400000:
            raise HTTPException(status_code=422, detail="week_start_date must be within the current week")
        week_start = request.week_start_date

    if not request.force_regenerate:
        existing = db.query(WeeklyPlanRecord).filter(
            WeeklyPlanRecord.user_id == user.id,
            WeeklyPlanRecord.is_active.is_(True),
            WeeklyPlanRecord.week_start_date >= week_start - 86400000,
            WeeklyPlanRecord.week_start_date <= week_start + 86400000,
        ).order_by(WeeklyPlanRecord.week_start_date.desc()).first()

        if existing and existing.meals:
            return WeeklyPlanDto(
                id=existing.id,
                week_start_date=existing.week_start_date,
                summary=existing.summary,
                is_active=existing.is_active,
                meals=[PlannedMealDto.model_validate(meal) for meal in existing.meals],
                groceries=[GroceryItemDto.model_validate(item) for item in existing.groceries],
            )

    preferences = db.query(UserPreference).filter(UserPreference.user_id == user.id).first()
    if not preferences:
        preferences = UserPreference(user_id=user.id)
        db.add(preferences)
        db.flush()

    pantry_records = db.query(PantryItemRecord).filter(PantryItemRecord.user_id == user.id).all()
    pantry_dtos = [PantryItemDto.model_validate(p) for p in pantry_records]

    try:
        import inspect
        sig = inspect.signature(generate_weekly_plan)
        if "pantry_items" in sig.parameters:
            plan = generate_weekly_plan(
                preferences,
                week_start,
                build_history_context(**_load_history(db, user)),
                pantry_items=pantry_dtos
            )
        else:
            plan = generate_weekly_plan(
                preferences,
                week_start,
                build_history_context(**_load_history(db, user))
            )
    except PlanGenerationError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    return _save_plan(db, user, plan)


@router.post(
    "/plans/current/meals/{day_of_week}/{meal_type}/eating-out",
    response_model=EatingOutResponse,
)
def suggest_eating_out_for_meal(
    day_of_week: int,
    meal_type: str,
    request: EatingOutRequest = EatingOutRequest(),
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if day_of_week not in range(7):
        raise HTTPException(status_code=422, detail="day_of_week must be between 0 and 6")
    plan = db.query(WeeklyPlanRecord).filter(
        WeeklyPlanRecord.user_id == user.id,
        WeeklyPlanRecord.is_active.is_(True),
    ).order_by(WeeklyPlanRecord.week_start_date.desc()).first()
    if not plan:
        raise HTTPException(status_code=404, detail="No active plan found")
    meal = db.query(PlannedMealRecord).filter(
        PlannedMealRecord.weekly_plan_id == plan.id,
        PlannedMealRecord.day_of_week == day_of_week,
        PlannedMealRecord.meal_type == meal_type.upper(),
    ).first()
    if not meal:
        raise HTTPException(status_code=404, detail="Meal not found")

    preferences = db.query(UserPreference).filter(UserPreference.user_id == user.id).first()
    search_area = preferences.venue_search_area.strip() if preferences else ""
    if not search_area:
        raise HTTPException(status_code=400, detail="Set a city or ZIP code in preferences to find nearby restaurants.")
    if not preferences:
        preferences = UserPreference(user_id=user.id)

    allergies = [item.allergen for item in db.query(AllergyIntoleranceRecord).filter(
        AllergyIntoleranceRecord.user_id == user.id,
        AllergyIntoleranceRecord.is_active.is_(True),
    ).all()]
    try:
        places = search_places(meal.title, meal.description, search_area, request.limit)
        venues = make_order_ideas(meal, preferences, allergies, places)
    except PlacesSearchError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except PlanGenerationError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    return EatingOutResponse(search_area=search_area, venues=venues)

@router.post("/plans", response_model=WeeklyPlanDto)
def save_weekly_plan(
    plan_dto: WeeklyPlanDto,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    return _save_plan(db, user, plan_dto)


@router.post("/plans/current/groceries", response_model=GroceryItemDto)
def add_grocery_item(
    item: GroceryItemCreate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    plan = db.query(WeeklyPlanRecord).filter(
        WeeklyPlanRecord.user_id == user.id,
        WeeklyPlanRecord.is_active.is_(True),
    ).first()
    if not plan:
        raise HTTPException(status_code=404, detail="No active plan found")
    record = GroceryItemRecord(weekly_plan_id=plan.id, **item.model_dump())
    db.add(record)
    db.commit()
    db.refresh(record)
    return GroceryItemDto.model_validate(record)


@router.patch("/plans/current/groceries", response_model=GroceryItemDto)
def update_current_grocery_item(
    update: CurrentGroceryUpdate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    plan = db.query(WeeklyPlanRecord).filter(
        WeeklyPlanRecord.user_id == user.id,
        WeeklyPlanRecord.is_active.is_(True),
    ).first()
    if not plan:
        raise HTTPException(status_code=404, detail="No active plan found")
    item = db.query(GroceryItemRecord).filter(
        GroceryItemRecord.weekly_plan_id == plan.id,
        GroceryItemRecord.name == update.name,
        GroceryItemRecord.category == update.category,
    ).first()
    if not item:
        raise HTTPException(status_code=404, detail="Grocery item not found")
    if update.quantity is not None:
        item.quantity = update.quantity
    if update.is_purchased is not None:
        item.is_purchased = update.is_purchased
    db.commit()
    db.refresh(item)
    return GroceryItemDto.model_validate(item)


@router.patch("/groceries/{item_id}", response_model=GroceryItemDto)
def update_grocery_item(
    item_id: int,
    update: GroceryItemUpdate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    item = db.query(GroceryItemRecord).join(WeeklyPlanRecord).filter(
        GroceryItemRecord.id == item_id,
        WeeklyPlanRecord.user_id == user.id,
    ).first()
    if not item:
        raise HTTPException(status_code=404, detail="Grocery item not found")
    for field, value in update.model_dump(exclude_unset=True).items():
        setattr(item, field, value)
    db.commit()
    db.refresh(item)
    return GroceryItemDto.model_validate(item)


@router.delete("/groceries/{item_id}")
def delete_grocery_item(
    item_id: int,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    item = db.query(GroceryItemRecord).join(WeeklyPlanRecord).filter(
        GroceryItemRecord.id == item_id,
        WeeklyPlanRecord.user_id == user.id,
    ).first()
    if not item:
        raise HTTPException(status_code=404, detail="Grocery item not found")
    db.delete(item)
    db.commit()
    return {"status": "success"}


@router.get("/meal-logs", response_model=list[MealLogDto])
def list_meal_logs(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    backfill_completed_meal_logs(db, user)
    return db.query(MealLogRecord).filter(
        MealLogRecord.user_id == user.id
    ).order_by(MealLogRecord.timestamp.desc()).limit(200).all()


@router.post("/meal-logs", response_model=MealLogDto, status_code=201)
def create_meal_log(
    item: MealLogCreate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    values = item.model_dump(exclude={"timestamp"})
    if item.timestamp is not None:
        values["timestamp"] = item.timestamp
    record = MealLogRecord(user_id=user.id, **values)
    db.add(record)
    db.commit()
    db.refresh(record)
    return MealLogDto.model_validate(record)


@router.get("/health-logs", response_model=list[HealthLogDto])
def list_health_logs(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    return db.query(HealthLogRecord).filter(
        HealthLogRecord.user_id == user.id
    ).order_by(HealthLogRecord.timestamp.desc()).limit(200).all()


@router.post("/health-logs", response_model=HealthLogDto, status_code=201)
def create_health_log(
    item: HealthLogCreate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    values = item.model_dump(exclude={"timestamp"})
    if item.timestamp is not None:
        values["timestamp"] = item.timestamp
    if item.meal_log_id is not None:
        meal = db.query(MealLogRecord).filter(
            MealLogRecord.id == item.meal_log_id,
            MealLogRecord.user_id == user.id,
        ).first()
        if not meal:
            raise HTTPException(status_code=404, detail="Meal log not found")
    record = HealthLogRecord(user_id=user.id, **values)
    db.add(record)
    db.commit()
    db.refresh(record)
    return HealthLogDto.model_validate(record)


@router.get("/allergies", response_model=list[AllergyDto])
def list_allergies(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    return db.query(AllergyIntoleranceRecord).filter(
        AllergyIntoleranceRecord.user_id == user.id
    ).order_by(AllergyIntoleranceRecord.allergen.asc()).all()


@router.post("/allergies", response_model=AllergyDto, status_code=201)
def create_allergy(
    item: AllergyCreate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    record = AllergyIntoleranceRecord(user_id=user.id, **item.model_dump())
    db.add(record)
    db.commit()
    db.refresh(record)
    return AllergyDto.model_validate(record)


@router.patch("/allergies/by-name/{allergen}", response_model=AllergyDto)
def update_allergy_by_name(
    allergen: str,
    update: AllergyUpdate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    record = db.query(AllergyIntoleranceRecord).filter(
        AllergyIntoleranceRecord.user_id == user.id,
        AllergyIntoleranceRecord.allergen.ilike(allergen),
    ).first()
    if not record:
        raise HTTPException(status_code=404, detail="Allergy not found")
    for field, value in update.model_dump(exclude_unset=True).items():
        setattr(record, field, value)
    db.commit()
    db.refresh(record)
    return AllergyDto.model_validate(record)


@router.patch("/allergies/{allergy_id}", response_model=AllergyDto)
def update_allergy(
    allergy_id: int,
    update: AllergyUpdate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    record = db.query(AllergyIntoleranceRecord).filter(
        AllergyIntoleranceRecord.id == allergy_id,
        AllergyIntoleranceRecord.user_id == user.id,
    ).first()
    if not record:
        raise HTTPException(status_code=404, detail="Allergy not found")
    for field, value in update.model_dump(exclude_unset=True).items():
        setattr(record, field, value)
    db.commit()
    db.refresh(record)
    return AllergyDto.model_validate(record)


@router.delete("/allergies/{allergy_id}")
def delete_allergy(
    allergy_id: int,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    record = db.query(AllergyIntoleranceRecord).filter(
        AllergyIntoleranceRecord.id == allergy_id,
        AllergyIntoleranceRecord.user_id == user.id,
    ).first()
    if not record:
        raise HTTPException(status_code=404, detail="Allergy not found")
    db.delete(record)
    db.commit()
    return {"status": "success"}

@router.put("/meals/{meal_id}/complete")
def complete_meal(
    meal_id: int,
    req: MealCompletionRequest,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    meal = db.query(PlannedMealRecord).join(WeeklyPlanRecord).filter(
        PlannedMealRecord.id == meal_id,
        WeeklyPlanRecord.user_id == user.id
    ).first()

    if not meal:
        raise HTTPException(status_code=404, detail="Meal not found")

    _apply_meal_completion(db, user, meal, req.is_completed, req.adjustment_feedback)
    db.commit()
    return {"status": "success", "id": meal.id}


@router.put("/plans/current/meals/{day_of_week}/{meal_type}/complete")
def complete_current_plan_meal(
    day_of_week: int,
    meal_type: str,
    request: PlannedMealCompletionRequest,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    plan = db.query(WeeklyPlanRecord).filter(
        WeeklyPlanRecord.user_id == user.id,
        WeeklyPlanRecord.is_active.is_(True),
    ).first()
    if not plan:
        raise HTTPException(status_code=404, detail="No active plan found")
    meal = db.query(PlannedMealRecord).filter(
        PlannedMealRecord.weekly_plan_id == plan.id,
        PlannedMealRecord.day_of_week == day_of_week,
        PlannedMealRecord.meal_type == meal_type.upper(),
    ).first()
    if not meal:
        raise HTTPException(status_code=404, detail="Meal not found")

    _apply_meal_completion(db, user, meal, request.is_completed, request.adjustment_feedback)
    db.commit()
    return {"status": "success", "day_of_week": day_of_week, "meal_type": meal.meal_type}


@router.post("/plans/current/meals/{day_of_week}/{meal_type}/customize", response_model=PlannedMealDto)
def customize_current_plan_meal(
    day_of_week: int,
    meal_type: str,
    request: MealFeedbackRequest,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if day_of_week not in range(7):
        raise HTTPException(status_code=422, detail="day_of_week must be between 0 and 6")
    plan = db.query(WeeklyPlanRecord).filter(
        WeeklyPlanRecord.user_id == user.id,
        WeeklyPlanRecord.is_active.is_(True),
    ).first()
    if not plan:
        raise HTTPException(status_code=404, detail="No active plan found")
    meal = db.query(PlannedMealRecord).filter(
        PlannedMealRecord.weekly_plan_id == plan.id,
        PlannedMealRecord.day_of_week == day_of_week,
        PlannedMealRecord.meal_type == meal_type.upper(),
    ).first()
    if not meal:
        raise HTTPException(status_code=404, detail="Meal not found")
    preferences = db.query(UserPreference).filter(UserPreference.user_id == user.id).first()
    if not preferences:
        preferences = UserPreference(user_id=user.id)
        db.add(preferences)
        db.flush()
    allergies = [item.allergen for item in db.query(AllergyIntoleranceRecord).filter(
        AllergyIntoleranceRecord.user_id == user.id,
        AllergyIntoleranceRecord.is_active.is_(True),
    ).all()]
    try:
        updated = customize_meal(meal, preferences, allergies, request.feedback)
        validated = PlannedMealDto.model_validate({
            **updated,
            "day_of_week": meal.day_of_week,
            "meal_type": meal.meal_type,
            "is_completed": meal.is_completed,
            "adjustment_feedback": f"Updated to: {request.feedback}",
        })
    except PlanGenerationError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=502, detail="OpenAI returned an invalid customized meal.") from exc

    for field in (
        "title", "description", "ingredients", "instructions", "prep_time_minutes",
        "cook_time_minutes", "servings", "estimated_calories", "estimated_sugar_grams",
        "estimated_protein_grams", "estimated_carbs_grams", "estimated_fat_grams", "rationale",
    ):
        setattr(meal, field, getattr(validated, field))
    meal.adjustment_feedback = validated.adjustment_feedback
    db.commit()
    db.refresh(meal)
    return PlannedMealDto.model_validate(meal)


@router.post("/allergies/analyze")
def analyze_user_allergy_feedback(
    request: AllergyAnalysisRequest,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    known = [item.allergen for item in db.query(AllergyIntoleranceRecord).filter(
        AllergyIntoleranceRecord.user_id == user.id,
        AllergyIntoleranceRecord.is_active.is_(True),
    ).all()]
    try:
        suggestions = analyze_allergy_feedback(
            [event.model_dump() for event in request.events],
            known,
        )
    except PlanGenerationError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc

    created = []
    for suggestion in suggestions:
        if any(name.casefold() == suggestion["allergen"].casefold() for name in known):
            continue
        record = AllergyIntoleranceRecord(user_id=user.id, **suggestion, is_active=True)
        db.add(record)
        created.append(record)
    db.commit()
    for record in created:
        db.refresh(record)
    return [AllergyDto.model_validate(record) for record in created]

@router.put("/meals/{meal_id}/customize", response_model=PlannedMealDto)
def customize_meal_by_id(
    meal_id: int,
    req: MealCustomizeRequest,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    meal = db.query(PlannedMealRecord).join(WeeklyPlanRecord).filter(
        PlannedMealRecord.id == meal_id,
        WeeklyPlanRecord.user_id == user.id
    ).first()

    if not meal:
        raise HTTPException(status_code=404, detail="Meal not found")

    meal.title = req.title
    meal.description = req.description
    meal.ingredients = req.ingredients
    meal.instructions = req.instructions
    meal.prep_time_minutes = req.prep_time_minutes
    meal.cook_time_minutes = req.cook_time_minutes
    meal.servings = req.servings
    meal.estimated_calories = req.estimated_calories
    meal.estimated_sugar_grams = req.estimated_sugar_grams
    meal.estimated_protein_grams = req.estimated_protein_grams
    meal.estimated_carbs_grams = req.estimated_carbs_grams
    meal.estimated_fat_grams = req.estimated_fat_grams
    meal.rationale = req.rationale
    if req.adjustment_feedback:
        meal.adjustment_feedback = req.adjustment_feedback

    db.commit()
    db.refresh(meal)
    return PlannedMealDto.model_validate(meal)
