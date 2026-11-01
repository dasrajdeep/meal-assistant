import os
from pydantic_settings import BaseSettings

class Settings(BaseSettings):
    ENV: str = os.getenv("ENV", "development")
    GOOGLE_CLIENT_ID: str = os.getenv(
        "GOOGLE_CLIENT_ID",
        "YOUR_GOOGLE_WEB_CLIENT_ID.apps.googleusercontent.com"
    )
    OPENAI_SECRET_VERSION: str = os.getenv("OPENAI_SECRET_VERSION", "")
    GOOGLE_PLACES_SECRET_VERSION: str = os.getenv("GOOGLE_PLACES_SECRET_VERSION", "")

    # Database connection parameters
    DB_USER: str = os.getenv("DB_USER", "postgres")
    DB_PASSWORD: str = os.getenv("DB_PASSWORD", "postgres")
    DB_NAME: str = os.getenv("DB_NAME", "mymeals")
    DB_HOST: str = os.getenv("DB_HOST", "localhost")
    DB_PORT: str = os.getenv("DB_PORT", "5432")

    # GCP Cloud SQL Connection Name (e.g. "my-project:region:instance")
    CLOUD_SQL_CONNECTION_NAME: str = os.getenv("CLOUD_SQL_CONNECTION_NAME", "")

    # Optional raw DATABASE_URL override
    DATABASE_URL: str = os.getenv("DATABASE_URL", "")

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
