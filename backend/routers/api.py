from fastapi import APIRouter, Depends, HTTPException
from sqlalchemy.orm import Session
from database import get_db
from models import (
    AllergyIntoleranceRecord, HealthLogRecord, MealLogRecord, User, UserPreference,
    WeeklyPlanRecord, PlannedMealRecord, GroceryItemRecord
)
from schemas import (
    TokenVerificationRequest, UserResponse, UserPreferencesDto,
    WeeklyPlanDto, PlannedMealDto, GroceryItemDto,
    MealCompletionRequest, MealCustomizeRequest, PlanGenerationRequest,
    GroceryItemCreate, GroceryItemUpdate, CurrentGroceryUpdate, MealLogCreate, MealLogDto,
    HealthLogCreate, HealthLogDto, AllergyCreate, AllergyUpdate, AllergyDto,
    MealFeedbackRequest, AllergyAnalysisRequest, PlannedMealCompletionRequest,
    PlannedMealSourceRequest
)
from auth import get_current_user, verify_google_id_token, get_or_create_user
from plan_generation import (
    PlanGenerationError, analyze_allergy_feedback, customize_meal,
    current_week_start_timestamp, generate_weekly_plan
)

router = APIRouter(prefix="/api", tags=["API"])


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
            source_url=meal.source_url,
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
    pref.typical_ingredients = pref_dto.typical_ingredients
    pref.preferred_recipe_sources = pref_dto.preferred_recipe_sources
    pref.custom_notes = pref_dto.custom_notes
    pref.daily_calories = pref_dto.daily_calories

    db.commit()
    db.refresh(pref)
    return pref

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
    if not request.force_regenerate:
        existing = db.query(WeeklyPlanRecord).filter(
            WeeklyPlanRecord.user_id == user.id,
            WeeklyPlanRecord.week_start_date == current_week_start_timestamp(),
            WeeklyPlanRecord.is_active.is_(True),
        ).first()
        if existing:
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

    try:
        plan = generate_weekly_plan(preferences, current_week_start_timestamp())
    except PlanGenerationError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    return _save_plan(db, user, plan)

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

    meal.is_completed = req.is_completed
    if req.adjustment_feedback is not None:
        meal.adjustment_feedback = req.adjustment_feedback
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

    was_completed = meal.is_completed
    meal.is_completed = request.is_completed
    if request.adjustment_feedback is not None:
        meal.adjustment_feedback = request.adjustment_feedback
    if request.is_completed and not was_completed:
        db.add(MealLogRecord(
            user_id=user.id,
            title=meal.title,
            description=meal.description,
            source="PLANNED",
            ingredients=meal.ingredients,
            adjustments=request.adjustment_feedback,
            calories=meal.estimated_calories,
            sugar_grams=meal.estimated_sugar_grams,
        ))
    db.commit()
    return {"status": "success", "day_of_week": day_of_week, "meal_type": meal.meal_type}

@router.patch("/plans/current/meals/{day_of_week}/{meal_type}/source", response_model=PlannedMealDto)
def update_current_plan_meal_source(
    day_of_week: int,
    meal_type: str,
    request: PlannedMealSourceRequest,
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
    meal.source_url = request.source_url
    db.commit()
    db.refresh(meal)
    return PlannedMealDto.model_validate(meal)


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
def customize_meal(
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
