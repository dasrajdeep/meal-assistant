from fastapi import APIRouter, Request, Depends, HTTPException, status
from fastapi.responses import HTMLResponse, JSONResponse, RedirectResponse
from fastapi.templating import Jinja2Templates
from sqlalchemy.orm import Session
from database import get_db
from models import (
    AllergyIntoleranceRecord, HealthLogRecord, MealLogRecord, PantryItemRecord, User, UserPreference,
    WeeklyPlanRecord, GroceryItemRecord
)
from auth import verify_google_id_token, get_or_create_user
from routers.api import backfill_completed_meal_logs, _usable_persona, _inventory_budget
from plan_generation import persona_setting
from config import settings
import os
import time

router = APIRouter(tags=["Web UI"])

templates_dir = os.path.join(os.path.dirname(__file__), "..", "templates")
templates = Jinja2Templates(directory=templates_dir)
templates.env.globals["debug_available"] = lambda: settings.ENV == "development"

def get_web_user(request: Request, db: Session) -> User | None:
    token = request.cookies.get("user_session")
    if not token:
        return None
    try:
        idinfo = verify_google_id_token(token)
        return get_or_create_user(db, idinfo)
    except Exception:
        return None

@router.get("/", response_class=HTMLResponse)
def index(request: Request, db: Session = Depends(get_db)):
    user = get_web_user(request, db)
    if user:
        return RedirectResponse(url="/dashboard")
    return templates.TemplateResponse(
        request=request,
        name="index.html",
        context={
            "user": None,
            "google_client_id": settings.GOOGLE_CLIENT_ID
        }
    )

@router.post("/auth/google")
async def web_google_auth(request: Request, db: Session = Depends(get_db)):
    data = await request.json()
    id_token = data.get("id_token")
    if not id_token:
        raise HTTPException(status_code=400, detail="Missing ID token")

    idinfo = verify_google_id_token(id_token)
    user = get_or_create_user(db, idinfo)

    response = JSONResponse(content={"status": "success", "user": user.display_name})
    response.set_cookie(
        key="user_session",
        value=id_token,
        httponly=True,
        max_age=max(0, int(idinfo["exp"] - time.time())),
        samesite="lax",
        secure=settings.ENV != "development"
    )
    return response

@router.get("/logout")
def logout():
    response = RedirectResponse(url="/", status_code=status.HTTP_303_SEE_OTHER)
    response.delete_cookie("user_session")
    return response

@router.get("/dashboard", response_class=HTMLResponse)
def dashboard(request: Request, db: Session = Depends(get_db)):
    user = get_web_user(request, db)
    if not user:
        return RedirectResponse(url="/")

    return templates.TemplateResponse(
        request=request,
        name="dashboard.html",
        context={
            "user": user
        }
    )

@router.get("/food-persona", response_class=HTMLResponse)
@router.get("/preferences", response_class=HTMLResponse)
def preferences_page(request: Request, db: Session = Depends(get_db)):
    user = get_web_user(request, db)
    if not user:
        return RedirectResponse(url="/")

    pref = db.query(UserPreference).filter(UserPreference.user_id == user.id).first()
    if not pref:
        pref = UserPreference(user_id=user.id)
        db.add(pref)
        db.commit()
        db.refresh(pref)

    return templates.TemplateResponse(
        request=request,
        name="preferences.html",
        context={
            "user": user,
            "pref": pref
        }
    )

@router.get("/groceries", response_class=HTMLResponse)
def groceries_page(request: Request, db: Session = Depends(get_db)):
    user = get_web_user(request, db)
    if not user:
        return RedirectResponse(url="/")

    plan = db.query(WeeklyPlanRecord).filter(
        WeeklyPlanRecord.user_id == user.id,
        WeeklyPlanRecord.is_active == True
    ).order_by(WeeklyPlanRecord.week_start_date.desc()).first()

    groceries = []
    if plan:
        groceries = db.query(GroceryItemRecord).filter(GroceryItemRecord.weekly_plan_id == plan.id).order_by(GroceryItemRecord.category.asc()).all()
    pref = db.query(UserPreference).filter(UserPreference.user_id == user.id).first()

    return templates.TemplateResponse(
        request=request,
        name="groceries.html",
        context={
            "user": user,
            "groceries": groceries,
            "plan": plan,
            "max_items": persona_setting(_usable_persona(db, user), pref, "max_grocery_items"),
            "inventory_budget": _inventory_budget(db, user),
        }
    )


@router.get("/pantry", response_class=HTMLResponse)
def pantry_page(request: Request, db: Session = Depends(get_db)):
    user = get_web_user(request, db)
    if not user:
        return RedirectResponse(url="/")
    pantry_items = db.query(PantryItemRecord).filter(
        PantryItemRecord.user_id == user.id
    ).order_by(PantryItemRecord.category.asc(), PantryItemRecord.name.asc()).all()
    return templates.TemplateResponse(
        request=request,
        name="pantry.html",
        context={"user": user, "pantry_items": pantry_items},
    )


@router.get("/meals", response_class=HTMLResponse)
def meals_page(request: Request, db: Session = Depends(get_db)):
    user = get_web_user(request, db)
    if not user:
        return RedirectResponse(url="/")
    backfill_completed_meal_logs(db, user)
    meals = db.query(MealLogRecord).filter(
        MealLogRecord.user_id == user.id
    ).order_by(MealLogRecord.timestamp.desc()).limit(100).all()
    return templates.TemplateResponse(
        request=request,
        name="meals.html",
        context={"user": user, "meals": meals},
    )


@router.get("/health-checkins", response_class=HTMLResponse)
def health_page(request: Request, db: Session = Depends(get_db)):
    user = get_web_user(request, db)
    if not user:
        return RedirectResponse(url="/")
    logs = db.query(HealthLogRecord).filter(
        HealthLogRecord.user_id == user.id
    ).order_by(HealthLogRecord.timestamp.desc()).limit(100).all()
    allergies = db.query(AllergyIntoleranceRecord).filter(
        AllergyIntoleranceRecord.user_id == user.id,
        AllergyIntoleranceRecord.is_active.is_(True),
    ).order_by(AllergyIntoleranceRecord.allergen.asc()).all()
    meals = db.query(MealLogRecord).filter(
        MealLogRecord.user_id == user.id
    ).order_by(MealLogRecord.timestamp.desc()).limit(5).all()
    requested_meal = request.query_params.get("meal_id", "")
    selected_meal = None
    if requested_meal.isdigit():
        selected_meal = db.query(MealLogRecord).filter(
            MealLogRecord.id == int(requested_meal),
            MealLogRecord.user_id == user.id,
        ).first()
        if selected_meal and all(meal.id != selected_meal.id for meal in meals):
            meals = [selected_meal, *meals[:4]]
    return templates.TemplateResponse(
        request=request,
        name="health.html",
        context={"user": user, "logs": logs, "allergies": allergies, "meals": meals,
                 "selected_meal_id": selected_meal.id if selected_meal else None},
    )


@router.get("/allergies", response_class=HTMLResponse)
def allergies_page(request: Request, db: Session = Depends(get_db)):
    user = get_web_user(request, db)
    if not user:
        return RedirectResponse(url="/")
    return RedirectResponse(url="/health-checkins#allergies", status_code=status.HTTP_303_SEE_OTHER)
