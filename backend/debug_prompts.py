from collections import OrderedDict, deque
from contextvars import ContextVar
from threading import Lock
from time import time
from urllib.parse import urlsplit

_active_capture = ContextVar("active_prompt_capture", default=None)
_records = OrderedDict()
_lock = Lock()
_ttl_seconds = 1800
_max_users = 100
_max_records = 30


def is_same_origin(request):
    origin = request.headers.get("origin")
    if not origin:
        return True
    parsed = urlsplit(origin)
    return parsed.scheme == request.url.scheme and parsed.netloc == request.headers.get("host")


def begin_capture(subject: str, path: str):
    return _active_capture.set((subject, path))


def end_capture(token):
    _active_capture.reset(token)


def _prune(now: float):
    for subject in list(_records):
        retained = deque((item for item in _records[subject] if now - item["timestamp"] < _ttl_seconds), maxlen=_max_records)
        if retained:
            _records[subject] = retained
        else:
            del _records[subject]


def capture_prompt(model: str, system_prompt: str, user_prompt: str):
    active = _active_capture.get()
    if active is None:
        return
    subject, path = active
    now = time()
    with _lock:
        _prune(now)
        if subject not in _records:
            while len(_records) >= _max_users:
                _records.popitem(last=False)
            _records[subject] = deque(maxlen=_max_records)
        _records[subject].append({
            "timestamp": now,
            "path": path,
            "model": model,
            "messages": [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": user_prompt},
            ],
        })
        _records.move_to_end(subject)


def get_prompts(subject: str):
    with _lock:
        _prune(time())
        return list(reversed(_records.get(subject, ())))


def clear_prompts(subject: str):
    with _lock:
        _records.pop(subject, None)