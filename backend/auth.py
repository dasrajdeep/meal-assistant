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
        # Development fallback: support direct email, mock tokens, or expired/audience-mismatched JWTs during dev testing
        if settings.ENV == "development":
            if token_string.startswith("mock-token-"):
                email = token_string.replace("mock-token-", "")
                return {
                    "sub": f"mock-{email}",
                    "email": email,
                    "name": email.split("@")[0].title(),
                    "picture": None,
                    "exp": int(time.time()) + 3600
                }
            if "@" in token_string and not token_string.startswith("eyJ"):
                email = token_string.strip()
                return {
                    "sub": f"dev-{email}",
                    "email": email,
                    "name": email.split("@")[0].title(),
                    "picture": None,
                    "exp": int(time.time()) + 3600
                }
            # If it's a JWT that expired or has client ID variance in development, decode payload without external library
            try:
                import base64
                import json
                parts = token_string.split(".")
                if len(parts) >= 2:
                    padded = parts[1] + "=" * (-len(parts[1]) % 4)
                    payload_bytes = base64.urlsafe_b64decode(padded)
                    unverified = json.loads(payload_bytes.decode("utf-8"))
                    if "email" in unverified:
                        return {
                            "sub": unverified.get("sub", unverified["email"]),
                            "email": unverified["email"],
                            "name": unverified.get("name", unverified["email"].split("@")[0].title()),
                            "picture": unverified.get("picture"),
                            "exp": int(time.time()) + 86400
                        }
            except Exception:
                pass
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
