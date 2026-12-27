import time
from sqlalchemy import (
    Column, Integer, String, Boolean, BigInteger, Float,
    ForeignKey, Text, JSON
)
from sqlalchemy.orm import relationship
from database import Base

class User(Base):
    __tablename__ = "users"

    id = Column(Integer, primary_key=True, index=True)
    google_id = Column(String(255), unique=True, index=True, nullable=False)
    email = Column(String(255), unique=True, index=True, nullable=False)
    display_name = Column(String(255), default="User")
    photo_url = Column(Text, nullable=True)
    created_at = Column(BigInteger, default=lambda: int(time.time() * 1000))

    preferences = relationship("UserPreference", back_populates="user", uselist=False, cascade="all, delete-orphan")
    plans = relationship("WeeklyPlanRecord", back_populates="user", cascade="all, delete-orphan")
    meal_logs = relationship("MealLogRecord", back_populates="user", cascade="all, delete-orphan")
    health_logs = relationship("HealthLogRecord", back_populates="user", cascade="all, delete-orphan")
    allergies = relationship("AllergyIntoleranceRecord", back_populates="user", cascade="all, delete-orphan")
    pantry_items = relationship("PantryItemRecord", back_populates="user", cascade="all, delete-orphan")

class UserPreference(Base):
    __tablename__ = "user_preferences"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), unique=True, nullable=False)

    primary_goal = Column(String(255), default="Low Sugar Diet")
    native_cuisine = Column(String(255), default="")
    staple_foods = Column(Text, default="")
    breakfast_preferences = Column(Text, default="")
    typical_ingredients = Column(Text, default="")
    preferred_recipe_sources = Column(Text, default="")
    custom_notes = Column(Text, default="")
    daily_calories = Column(Integer, default=2200)
    venue_search_area = Column(String(255), default="", nullable=False)
    max_grocery_items = Column(Integer, nullable=True)
    updated_at = Column(BigInteger, default=lambda: int(time.time() * 1000), nullable=False)

    user = relationship("User", back_populates="preferences")

class UserPersona(Base):
    __tablename__ = "user_personas"

    id = Column(Integer, primary_key=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), unique=True, nullable=False)
    summary = Column(JSON, nullable=True)
    source_revision = Column(Integer, default=0, nullable=False)
    generated_revision = Column(Integer, nullable=True)
    generation_attempt = Column(Integer, default=0, nullable=False)
    status = Column(String(20), default="stale", nullable=False)
    error = Column(Text, nullable=True)
    updated_at = Column(BigInteger, nullable=True)

class PersonaFeedback(Base):
    __tablename__ = "persona_feedback"

    id = Column(Integer, primary_key=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    text = Column(Text, nullable=False)
    created_at = Column(BigInteger, default=lambda: int(time.time() * 1000), nullable=False)

class WeeklyPlanRecord(Base):
    __tablename__ = "weekly_plans"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False)
    week_start_date = Column(BigInteger, nullable=False, index=True)
    summary = Column(Text, default="")
    is_active = Column(Boolean, default=True)
    stage = Column(String(20), default="PLANNED", nullable=False)  # GROCERIES = list built, meals not planned yet
    created_at = Column(BigInteger, default=lambda: int(time.time() * 1000))

    user = relationship("User", back_populates="plans")
    meals = relationship("PlannedMealRecord", back_populates="plan", cascade="all, delete-orphan")
    groceries = relationship("GroceryItemRecord", back_populates="plan", cascade="all, delete-orphan")

class PlannedMealRecord(Base):
    __tablename__ = "planned_meals"

    id = Column(Integer, primary_key=True, index=True)
    weekly_plan_id = Column(Integer, ForeignKey("weekly_plans.id", ondelete="CASCADE"), nullable=False)
    day_of_week = Column(Integer, nullable=False) # 0=Sat, 1=Sun, ..., 6=Fri
    meal_type = Column(String(50), nullable=False) # BREAKFAST, LUNCH, DINNER, SNACK
    title = Column(String(255), nullable=False)
    description = Column(Text, default="")
    ingredients = Column(JSON, default=list) # List of strings
    instructions = Column(JSON, default=list) # List of step strings
    prep_time_minutes = Column(Integer, nullable=True)
    cook_time_minutes = Column(Integer, nullable=True)
    servings = Column(Integer, default=1)
    estimated_calories = Column(Integer, nullable=True)
    estimated_sugar_grams = Column(Float, nullable=True)
    estimated_protein_grams = Column(Float, nullable=True)
    estimated_carbs_grams = Column(Float, nullable=True)
    estimated_fat_grams = Column(Float, nullable=True)
    rationale = Column(Text, default="")
    is_completed = Column(Boolean, default=False)
    adjustment_feedback = Column(Text, nullable=True)

    plan = relationship("WeeklyPlanRecord", back_populates="meals")

class GroceryItemRecord(Base):
    __tablename__ = "grocery_items"

    id = Column(Integer, primary_key=True, index=True)
    weekly_plan_id = Column(Integer, ForeignKey("weekly_plans.id", ondelete="CASCADE"), nullable=False)
    name = Column(String(255), nullable=False)
    quantity = Column(String(100), default="")
    category = Column(String(100), default="Pantry")
    is_purchased = Column(Boolean, default=False)
    transferred_to_pantry = Column(Boolean, default=False, nullable=False)
    is_manual = Column(Boolean, default=False, nullable=False)

    plan = relationship("WeeklyPlanRecord", back_populates="groceries")

class MealLogRecord(Base):
    __tablename__ = "meal_logs"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    title = Column(String(255), nullable=False)
    description = Column(Text, default="")
    source = Column(String(50), default="COOKED")
    meal_type = Column(String(50), nullable=True)
    restaurant_name = Column(String(255), nullable=True)
    timestamp = Column(BigInteger, default=lambda: int(time.time() * 1000), nullable=False)
    ingredients = Column(JSON, default=list)
    adjustments = Column(Text, nullable=True)
    calories = Column(Integer, nullable=True)
    sugar_grams = Column(Float, nullable=True)

    user = relationship("User", back_populates="meal_logs")
    health_logs = relationship("HealthLogRecord", back_populates="meal", cascade="all, delete-orphan")

class HealthLogRecord(Base):
    __tablename__ = "health_logs"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    meal_log_id = Column(Integer, ForeignKey("meal_logs.id", ondelete="SET NULL"), nullable=True, index=True)
    meal_title = Column(String(255), nullable=True)
    timestamp = Column(BigInteger, default=lambda: int(time.time() * 1000), nullable=False)
    energy_level = Column(Integer, default=3)
    digestion_status = Column(String(100), default="Normal")
    blood_sugar_status = Column(String(100), nullable=True)
    blood_sugar_value = Column(Float, nullable=True)
    weight = Column(Float, nullable=True)
    symptoms = Column(JSON, default=list)
    feedback_notes = Column(Text, default="")

    user = relationship("User", back_populates="health_logs")
    meal = relationship("MealLogRecord", back_populates="health_logs")

class AllergyIntoleranceRecord(Base):
    __tablename__ = "allergies_intolerances"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    allergen = Column(String(255), nullable=False)
    severity = Column(String(50), default="SUSPECTED")
    detected_reason = Column(Text, default="")
    is_active = Column(Boolean, default=True, nullable=False)
    detected_timestamp = Column(BigInteger, default=lambda: int(time.time() * 1000), nullable=False)

    user = relationship("User", back_populates="allergies")

class PantryItemRecord(Base):
    __tablename__ = "pantry_items"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    name = Column(String(255), nullable=False)
    quantity = Column(String(100), default="")
    category = Column(String(100), default="Pantry")
    notes = Column(Text, default="")
    created_at = Column(BigInteger, default=lambda: int(time.time() * 1000), nullable=False)
    version = Column(Integer, default=1, nullable=False)

    user = relationship("User", back_populates="pantry_items")
