# MyMeals

MyMeals is an AI-assisted nutrition, grocery, pantry, and meal-planning application. It consists of a **FastAPI backend** (serving both a JSON REST API and a server-rendered web portal) and a **native Android client** built with Jetpack Compose and Room.

## Features

- **Food Persona & Preferences**: Builds and refines a personalized food persona from your health goals, native cuisine, staple foods, notes, and ongoing feedback.
- **On-Demand Meal Ideas & Eating Out**: Generates tailored meal ideas from your persona, pantry inventory, and optional requests, plus nearby restaurant order ideas via the Google Places API.
- **Grocery-First Workflow & Pantry Sync**: Generates weekly grocery lists within your configured inventory budget, preserves manually added items across list regeneration and week rollovers, and transfers purchased items into your pantry.
- **Meal & Health Tracking**: Logs cooked or eaten-out meals, records post-meal health check-ins/symptoms, and tracks suspected or confirmed food allergies and intolerances.
- **Multi-Client Experience**:
  - **Web Portal**: Server-rendered Jinja2 UI (`/dashboard`, `/groceries`, `/pantry`, `/meals`, `/health-checkins`, `/food-persona`).
  - **Android App**: Jetpack Compose UI with offline-capable Room persistence across five tabs (`Ideas`, `Grocery`, `Pantry`, `Meals`, `Persona`).

## Repository Structure

```text
MyMeals/
├── app/                     # Native Android app (Kotlin, Jetpack Compose, Room)
│   └── src/
│       ├── main/            # Activities, Compose screens, ViewModels, Room DB, API client
│       ├── test/            # Local JVM unit tests
│       └── androidTest/     # Instrumented tests (including Room migration tests)
├── backend/                 # FastAPI backend & Jinja2 web portal
│   ├── main.py              # App entry point, middleware, startup schema migrations
│   ├── models.py            # SQLAlchemy ORM models
│   ├── schemas.py           # Pydantic request/response DTOs
│   ├── auth.py              # Google ID token verification & dev auth helpers
│   ├── config.py            # Environment & database configuration
│   ├── plan_generation.py   # OpenAI-backed persona, grocery, and meal idea generation
│   ├── eating_out.py        # Google Places search & restaurant order suggestions
│   ├── routers/
│   │   ├── api.py           # REST API endpoints (/api/...)
│   │   └── web.py           # Server-rendered web portal routes
│   ├── templates/           # Jinja2 HTML templates
│   ├── test_api.py          # Backend unit & API integration tests
│   ├── docker-compose.yml   # Local Postgres + FastAPI development stack
│   ├── Dockerfile           # Container image for the backend service
│   └── app.yaml.example     # Google App Engine deployment template (copy to gitignored backend/app.yaml)
├── cloud_config.example.json # Cloud configuration template (copy to gitignored cloud_config.json)
├── build.gradle.kts         # Root Gradle configuration
└── settings.gradle.kts      # Gradle module configuration
```

## Tech Stack

- **Backend**: Python 3.11+, FastAPI, Uvicorn, SQLAlchemy 2, PostgreSQL (`psycopg2`), Jinja2, OpenAI API, Google Auth, Google Places API, Google Cloud Secret Manager.
- **Android**: Kotlin, Jetpack Compose (Material 3), Room + KSP, OkHttp, `kotlinx.serialization`, Android Credential Manager / Google Sign-In, Coil.

## Getting Started

### Prerequisites

- **Backend**: Python 3.11+ (or Docker & Docker Compose), PostgreSQL (for non-test runs), an OpenAI API key, and optionally a Google Places API key.
- **Android**: Android Studio with JDK 11+ and Android SDK (compileSdk 37, minSdk 24, targetSdk 34).

### 1. Configure Cloud & Backend Credentials

- **Cloud configuration** (shared by backend and Android):
  - Copy `cloud_config.example.json` to `cloud_config.json` in the repository root (gitignored) and fill in your GCP project ID, Google OAuth Web Client ID, Secret Manager resource paths, and Cloud SQL connection name.
  - Any value can also be overridden with environment variables (`GCP_PROJECT_ID`, `GOOGLE_CLIENT_ID`, `OPENAI_SECRET_VERSION`, `GOOGLE_PLACES_SECRET_VERSION`, `CLOUD_SQL_CONNECTION_NAME`).
- **OpenAI API key** (required for AI generation):
  - Set `OPENAI_API_KEY` in the environment, **or**
  - Create a gitignored `llm.json` in the repository root for local development:
    ```json
    {
      "provider": "openai",
      "api_key": "your-openai-api-key"
    }
    ```
- **Google Places API key** (optional, required for restaurant search):
  - Copy `backend/.env.example` to `backend/.env` and set `GOOGLE_PLACES_API_KEY`.
- **Google Sign-In**:
  - Configured via `google_client_id` in `cloud_config.json` (or `GOOGLE_CLIENT_ID` in the environment).
  - In `ENV=development`, Bearer tokens prefixed with `mock-token-<email>` or plain email strings are accepted for local testing.

### 2. Run the Backend

#### Option A: Docker Compose

```bash
cd backend
docker compose up --build
```

- Web portal & API: `http://localhost:8001` (health check at `http://localhost:8001/health`)
- PostgreSQL: `localhost:5433`

#### Option B: Local Python Environment

```bash
python -m venv .venv
# Windows (PowerShell)
.\.venv\Scripts\Activate.ps1
# macOS / Linux
source .venv/bin/activate

pip install -r backend/requirements.txt
cd backend
uvicorn main:app --host 0.0.0.0 --port 8001 --reload
```

Database connection settings can be configured via `DATABASE_URL` or `DB_USER`, `DB_PASSWORD`, `DB_NAME`, `DB_HOST`, and `DB_PORT` (see `backend/config.py`).

### 3. Run the Android App

1. Open the repository root in Android Studio.
2. Ensure `cloud_config.json` in the repository root contains your `google_client_id` and `gcp_project_id` (or set `GOOGLE_CLIENT_ID` / `GCP_PROJECT_ID` in your environment). Update `BACKEND_BASE_URL` in `app/build.gradle.kts` if needed to point at your backend instance.
3. Build and run the `app` configuration on an emulator or physical device.

## Running Tests

### Backend Tests

```bash
# Windows (PowerShell)
.\.venv\Scripts\python.exe -m unittest discover -s backend -p "test_*.py" -v

# macOS / Linux
python -m unittest discover -s backend -p "test_*.py" -v
```

### Android Tests

```bash
# Local JVM unit tests
./gradlew testDebugUnitTest

# Instrumented tests (requires an emulator or connected device)
./gradlew connectedDebugAndroidTest
```

## Deployment

Copy `backend/app.yaml.example` to `backend/app.yaml` (gitignored) and populate your Google App Engine, **Cloud SQL (PostgreSQL)**, and **Secret Manager** (`OPENAI_SECRET_VERSION`, `GOOGLE_PLACES_SECRET_VERSION`, `DB_PASSWORD`) settings before deploying with `gcloud app deploy`.
