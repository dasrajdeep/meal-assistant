from fastapi import Depends, HTTPException, status, Request
from fastapi.security import HTTPBearer, HTTPAuthorizationCredentials
from google.oauth2 import id_token
from google.auth.transport import requests as google_requests
from sqlalchemy.orm import Session
from database import get_db
from models import User, UserPreference
from config import settings
import time

security = HTTPBearer(auto_error=False)

def verify_google_id_token(token_string: str) -> dict:
    try:
        idinfo = id_token.verify_oauth2_token(
            token_string,
            google_requests.Request(),
            settings.GOOGLE_CLIENT_ID,
            clock_skew_in_seconds=5
        )
        return idinfo
    except Exception as e:
        # If running in local testing with mock/dev tokens
        if settings.ENV == "development" and token_string.startswith("mock-token-"):
            email = token_string.replace("mock-token-", "")
            return {
                "sub": f"mock-{email}",
                "email": email,
                "name": email.split("@")[0].title(),
                "picture": None,
                "exp": int(time.time()) + 3600
            }
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail=f"Invalid Google ID token: {str(e)}"
        )

def get_or_create_user(db: Session, idinfo: dict) -> User:
    google_id = idinfo.get("sub")
    email = idinfo.get("email")
    name = idinfo.get("name", "User")
    picture = idinfo.get("picture")

    user = db.query(User).filter(User.google_id == google_id).first()
    if not user:
        user = db.query(User).filter(User.email == email).first()
        if user:
            user.google_id = google_id
            user.display_name = name
            user.photo_url = picture
        else:
            user = User(
                google_id=google_id,
                email=email,
                display_name=name,
                photo_url=picture
            )
            db.add(user)
            db.flush()

            # Create default preferences
            pref = UserPreference(user_id=user.id)
            db.add(pref)
        db.commit()
        db.refresh(user)
    else:
        # Update user metadata
        user.display_name = name
        user.photo_url = picture
        db.commit()
        db.refresh(user)

    return user

def get_current_user(
    auth: HTTPAuthorizationCredentials = Depends(security),
    request: Request = None,
    db: Session = Depends(get_db)
) -> User:
    token = None
    if auth and auth.credentials:
        token = auth.credentials
    elif request and "user_session" in request.cookies:
        token = request.cookies.get("user_session")

    if not token:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Authentication token required"
        )

    idinfo = verify_google_id_token(token)
    return get_or_create_user(db, idinfo)
