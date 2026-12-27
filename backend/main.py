from fastapi import FastAPI, Request
from starlette.concurrency import run_in_threadpool
from sqlalchemy import inspect, text
from fastapi.middleware.cors import CORSMiddleware
from database import engine, Base
from routers.api import router as api_router
from routers.web import router as web_router
from auth import verify_google_id_token
from config import settings
from debug_prompts import begin_capture, end_capture, is_same_origin

# Ensure all database tables exist on startup
Base.metadata.create_all(bind=engine)

def migrate_inventory(database_engine):
    grocery_columns = {c["name"] for c in inspect(database_engine).get_columns("grocery_items")}
    if "transferred_to_pantry" not in grocery_columns:
        with database_engine.begin() as connection:
            connection.execute(text("ALTER TABLE grocery_items ADD COLUMN transferred_to_pantry BOOLEAN NOT NULL DEFAULT FALSE"))
            connection.execute(text("UPDATE grocery_items SET transferred_to_pantry = TRUE WHERE is_purchased = TRUE"))
    if "is_manual" not in grocery_columns:
        with database_engine.begin() as connection:
            connection.execute(text("ALTER TABLE grocery_items ADD COLUMN is_manual BOOLEAN NOT NULL DEFAULT FALSE"))
    if "version" not in {c["name"] for c in inspect(database_engine).get_columns("pantry_items")}:
        with database_engine.begin() as connection:
            connection.execute(text("ALTER TABLE pantry_items ADD COLUMN version INTEGER NOT NULL DEFAULT 1"))

migrate_inventory(engine)

# create_all does not add columns to existing tables.
if "meal_type" not in {c["name"] for c in inspect(engine).get_columns("meal_logs")}:
    with engine.begin() as connection:
        connection.execute(text("ALTER TABLE meal_logs ADD COLUMN meal_type VARCHAR(50)"))

if "venue_search_area" not in {c["name"] for c in inspect(engine).get_columns("user_preferences")}:
    with engine.begin() as connection:
        connection.execute(text("ALTER TABLE user_preferences ADD COLUMN venue_search_area VARCHAR(255) NOT NULL DEFAULT ''"))

if "max_grocery_items" not in {c["name"] for c in inspect(engine).get_columns("user_preferences")}:
    with engine.begin() as connection:
        connection.execute(text("ALTER TABLE user_preferences ADD COLUMN max_grocery_items INTEGER"))

if "stage" not in {c["name"] for c in inspect(engine).get_columns("weekly_plans")}:
    with engine.begin() as connection:
        connection.execute(text("ALTER TABLE weekly_plans ADD COLUMN stage VARCHAR(20) NOT NULL DEFAULT 'PLANNED'"))

# Recipe source links were removed from the app.
if "source_url" in {c["name"] for c in inspect(engine).get_columns("planned_meals")}:
    with engine.begin() as connection:
        connection.execute(text("ALTER TABLE planned_meals DROP COLUMN source_url"))

app = FastAPI(
    title="MyMeals API & Web Service",
    description="Backend API and Web Portal for MyMeals AI Clinical Nutrition & Meal Planning",
    version="1.0.0"
)

@app.middleware("http")
async def capture_debug_prompts(request: Request, call_next):
    capture = None
    if (settings.ENV == "development" and request.url.path.startswith("/api/")
            and request.headers.get("x-mymeals-debug") == "1" and is_same_origin(request)):
        session = request.cookies.get("user_session")
        if session:
            try:
                identity = await run_in_threadpool(verify_google_id_token, session)
                if identity.get("sub"):
                    capture = begin_capture(str(identity["sub"]), request.url.path)
            except Exception:
                pass
    try:
        return await call_next(request)
    finally:
        if capture is not None:
            end_capture(capture)

# CORS configuration for mobile clients & web browsers
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

# Mount Routers
app.include_router(web_router)
app.include_router(api_router)

@app.get("/health")
def health_check():
    return {"status": "healthy", "service": "mymeals-backend"}
