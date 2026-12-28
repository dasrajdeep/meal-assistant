import json
import os
from pathlib import Path
from pydantic_settings import BaseSettings


def _cloud_config_path() -> Path:
    return Path(os.getenv(
        "CLOUD_CONFIG_PATH",
        str(Path(__file__).resolve().parent.parent / "cloud_config.json"),
    ))


def load_cloud_config() -> dict:
    try:
        data = json.loads(_cloud_config_path().read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, json.JSONDecodeError):
        return {}


def _config_str(cloud_config: dict, key: str) -> str:
    value = cloud_config.get(key, "")
    return value.strip() if isinstance(value, str) else ""


class Settings(BaseSettings):
    ENV: str = "development"
    GCP_PROJECT_ID: str = ""
    GOOGLE_CLIENT_ID: str = ""
    OPENAI_SECRET_VERSION: str = ""
    GOOGLE_PLACES_SECRET_VERSION: str = ""

    # Database connection parameters
    DB_USER: str = "postgres"
    DB_PASSWORD: str = "postgres"
    DB_NAME: str = "mymeals"
    DB_HOST: str = "localhost"
    DB_PORT: str = "5432"

    # GCP Cloud SQL Connection Name (e.g. "my-project:region:instance")
    CLOUD_SQL_CONNECTION_NAME: str = ""

    # Optional raw DATABASE_URL override
    DATABASE_URL: str = ""

    def model_post_init(self, __context) -> None:
        cloud_config = load_cloud_config()
        if not self.GCP_PROJECT_ID.strip():
            self.GCP_PROJECT_ID = _config_str(cloud_config, "gcp_project_id")
        if not self.GOOGLE_CLIENT_ID.strip():
            self.GOOGLE_CLIENT_ID = _config_str(cloud_config, "google_client_id")
        if not self.OPENAI_SECRET_VERSION.strip():
            self.OPENAI_SECRET_VERSION = _config_str(cloud_config, "openai_secret_version")
        if not self.GOOGLE_PLACES_SECRET_VERSION.strip():
            self.GOOGLE_PLACES_SECRET_VERSION = _config_str(cloud_config, "google_places_secret_version")
        if not self.CLOUD_SQL_CONNECTION_NAME.strip() and self.ENV != "development":
            self.CLOUD_SQL_CONNECTION_NAME = _config_str(cloud_config, "cloud_sql_connection_name")

    @property
    def sqlalchemy_database_uri(self) -> str:
        if self.DATABASE_URL:
            # Handle postgres:// legacy prefix if present
            if self.DATABASE_URL.startswith("postgres://"):
                return self.DATABASE_URL.replace("postgres://", "postgresql://", 1)
            return self.DATABASE_URL

        # When running inside GCP App Engine connecting to Cloud SQL via Unix socket
        if self.CLOUD_SQL_CONNECTION_NAME:
            unix_socket_dir = f"/cloudsql/{self.CLOUD_SQL_CONNECTION_NAME}"
            return f"postgresql+psycopg2://{self.DB_USER}:{self.DB_PASSWORD}@/{self.DB_NAME}?host={unix_socket_dir}"

        # Default local/Docker PostgreSQL TCP connection
        return f"postgresql+psycopg2://{self.DB_USER}:{self.DB_PASSWORD}@{self.DB_HOST}:{self.DB_PORT}/{self.DB_NAME}"

settings = Settings()
