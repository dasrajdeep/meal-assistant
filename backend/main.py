from fastapi import FastAPI
from sqlalchemy import inspect, text
from fastapi.middleware.cors import CORSMiddleware
from database import engine, Base
from routers.api import router as api_router
from routers.web import router as web_router

# Ensure all database tables exist on startup
Base.metadata.create_all(bind=engine)

# create_all does not add columns to existing tables.
if "meal_type" not in {c["name"] for c in inspect(engine).get_columns("meal_logs")}:
    with engine.begin() as connection:
        connection.execute(text("ALTER TABLE meal_logs ADD COLUMN meal_type VARCHAR(50)"))

if "venue_search_area" not in {c["name"] for c in inspect(engine).get_columns("user_preferences")}:
    with engine.begin() as connection:
        connection.execute(text("ALTER TABLE user_preferences ADD COLUMN venue_search_area VARCHAR(255) NOT NULL DEFAULT ''"))

# Recipe source links were removed from the app.
if "source_url" in {c["name"] for c in inspect(engine).get_columns("planned_meals")}:
    with engine.begin() as connection:
        connection.execute(text("ALTER TABLE planned_meals DROP COLUMN source_url"))

app = FastAPI(
    title="MyMeals API & Web Service",
    description="Backend API and Web Portal for MyMeals AI Clinical Nutrition & Meal Planning",
    version="1.0.0"
)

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
