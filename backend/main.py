from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from database import engine, Base
from routers.api import router as api_router
from routers.web import router as web_router

# Ensure all database tables exist on startup
Base.metadata.create_all(bind=engine)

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
