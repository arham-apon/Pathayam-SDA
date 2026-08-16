"""Auth tests — dev mode, the UUID guard, and the JWKS rules that keep a refresh token
from being usable as an access token."""
import time
from datetime import datetime, timedelta, timezone

import httpx
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives import serialization
from jose import jwk, jwt
from starlette.requests import Request

from app import auth
from app.auth import Principal, current_principal, decode_access_token, fetch_jwks, require_admin
from app.config import Settings
from app.errors import ApiError

RIDER = "11111111-1111-4111-8111-111111111111"


def make_request(**headers: str) -> Request:
    raw = [(k.replace("_", "-").lower().encode(), v.encode()) for k, v in headers.items()]
    return Request({"type": "http", "method": "POST", "path": "/assistant/chat",
                    "headers": raw, "query_string": b""})


@pytest.fixture
def dev_mode(monkeypatch):
    monkeypatch.setattr(auth, "get_settings", lambda: Settings(pathayam_security_mode="dev"))


@pytest.fixture(scope="module")
def signing():
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    pem = key.private_bytes(serialization.Encoding.PEM,
                            serialization.PrivateFormat.PKCS8,
                            serialization.NoEncryption()).decode()
    public_pem = key.public_key().public_bytes(
        serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo).decode()
    public_jwk = jwk.construct(public_pem, "RS256").to_dict()
    public_jwk.update({"kid": "test-key", "use": "sig", "alg": "RS256"})
    return pem, {"keys": [public_jwk]}


def token_for(private_pem: str, **overrides) -> str:
    now = datetime.now(timezone.utc)
    claims = {"sub": RIDER, "iss": "pathayam-identity", "aud": ["pathayam"],
              "tokenType": "access", "roles": ["RIDER"],
              "iat": int(now.timestamp()), "exp": int((now + timedelta(minutes=15)).timestamp())}
    claims.update(overrides)
    return jwt.encode(claims, private_pem, algorithm="RS256", headers={"kid": "test-key"})


async def test_dev_mode_takes_identity_from_the_header(dev_mode):
    principal = await current_principal(make_request(X_User_Id=RIDER, X_User_Roles="RIDER,ADMIN"))
    assert principal.user_id == RIDER
    assert principal.roles == ["RIDER", "ADMIN"]


async def test_dev_mode_missing_user_id_is_401(dev_mode):
    with pytest.raises(ApiError) as caught:
        await current_principal(make_request())
    assert caught.value.status == 401


async def test_dev_mode_malformed_uuid_is_401(dev_mode):
    with pytest.raises(ApiError) as caught:
        await current_principal(make_request(X_User_Id="not-a-uuid"))
    assert caught.value.status == 401
    assert "UUID" in caught.value.message


async def test_dev_mode_still_forwards_a_bearer_token_when_one_is_present(dev_mode):
    principal = await current_principal(make_request(X_User_Id=RIDER, Authorization="Bearer abc123"))
    assert principal.token == "abc123"


async def test_admin_role_is_required_for_admin_endpoints(dev_mode):
    with pytest.raises(ApiError) as caught:
        await require_admin(make_request(X_User_Id=RIDER, X_User_Roles="RIDER"))
    assert caught.value.status == 403
    assert (await require_admin(make_request(X_User_Id=RIDER, X_User_Roles="ADMIN"))).user_id == RIDER


def test_jwks_mode_accepts_a_valid_access_token(signing):
    private_pem, jwks = signing
    principal = decode_access_token(token_for(private_pem), jwks, Settings())
    assert principal.user_id == RIDER and principal.roles == ["RIDER"]


def test_jwks_mode_rejects_a_refresh_token(signing):
    """A refresh token is an authorisation to mint an access token, not to call anything."""
    private_pem, jwks = signing
    with pytest.raises(ApiError) as caught:
        decode_access_token(token_for(private_pem, tokenType="refresh"), jwks, Settings())
    assert caught.value.status == 401
    assert "access token" in caught.value.message


def test_jwks_mode_rejects_a_foreign_issuer(signing):
    private_pem, jwks = signing
    with pytest.raises(ApiError):
        decode_access_token(token_for(private_pem, iss="somebody-else"), jwks, Settings())


def test_jwks_mode_rejects_a_wrong_audience(signing):
    private_pem, jwks = signing
    with pytest.raises(ApiError):
        decode_access_token(token_for(private_pem, aud=["another-platform"]), jwks, Settings())


def test_jwks_mode_rejects_an_expired_token(signing):
    private_pem, jwks = signing
    stale = datetime.now(timezone.utc) - timedelta(hours=2)
    with pytest.raises(ApiError):
        decode_access_token(token_for(private_pem, exp=int(stale.timestamp())), jwks, Settings())


def test_sixty_seconds_of_clock_skew_is_tolerated(signing):
    """A token that expired 30 s ago is still accepted; the services' clocks are not
    guaranteed to agree to the second."""
    private_pem, jwks = signing
    just_expired = datetime.now(timezone.utc) - timedelta(seconds=30)
    principal = decode_access_token(token_for(private_pem, exp=int(just_expired.timestamp())),
                                    jwks, Settings())
    assert principal.user_id == RIDER


def test_jwks_mode_rejects_a_token_signed_by_someone_else(signing):
    _, jwks = signing
    other = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    other_pem = other.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                    serialization.NoEncryption()).decode()
    with pytest.raises(ApiError):
        decode_access_token(token_for(other_pem), jwks, Settings())


async def test_jwks_is_cached_for_five_minutes():
    auth.reset_jwks_cache()
    fetches = []

    async def handler(request: httpx.Request) -> httpx.Response:
        fetches.append(request)
        return httpx.Response(200, json={"keys": []})

    transport = httpx.MockTransport(handler)
    original = httpx.AsyncClient

    def patched(*args, **kwargs):
        kwargs["transport"] = transport
        return original(*args, **kwargs)

    httpx.AsyncClient = patched  # type: ignore[assignment]
    try:
        settings = Settings()
        now = time.monotonic()
        await fetch_jwks(settings, now=now)
        await fetch_jwks(settings, now=now + 60)
        assert len(fetches) == 1
        await fetch_jwks(settings, now=now + auth.JWKS_CACHE_SECONDS + 1)
        assert len(fetches) == 2
    finally:
        httpx.AsyncClient = original  # type: ignore[assignment]
        auth.reset_jwks_cache()


def test_principal_role_check_is_case_insensitive():
    assert Principal(user_id=RIDER, roles=["admin"]).has_role("ADMIN")
    assert not Principal(user_id=RIDER, roles=["RIDER"]).has_role("ADMIN")


# --------------------------------------------------------------------------- jwks mode

@pytest.fixture
def jwks_mode(monkeypatch, signing):
    _, public_jwks = signing
    monkeypatch.setattr(auth, "get_settings", lambda: Settings(pathayam_security_mode="jwks"))
    auth.reset_jwks_cache()

    async def fake_fetch(settings, *, now=None):
        return public_jwks

    monkeypatch.setattr(auth, "fetch_jwks", fake_fetch)
    yield
    auth.reset_jwks_cache()


async def test_jwks_mode_accepts_a_bearer_token_end_to_end(jwks_mode, signing):
    private_pem, _ = signing
    principal = await current_principal(
        make_request(Authorization=f"Bearer {token_for(private_pem)}"))
    assert principal.user_id == RIDER
    # Forwarded, so the backend's own ownership check runs on the caller's credentials.
    assert principal.token is not None


async def test_jwks_mode_without_an_authorization_header_is_401(jwks_mode):
    with pytest.raises(ApiError) as caught:
        await current_principal(make_request())
    assert caught.value.status == 401


@pytest.mark.parametrize("header", ["", "Basic abc", "Bearer", "bearer   "])
async def test_a_header_that_is_not_a_bearer_token_is_401(jwks_mode, header):
    with pytest.raises(ApiError) as caught:
        await current_principal(make_request(Authorization=header))
    assert caught.value.status == 401


async def test_the_scheme_is_matched_case_insensitively(jwks_mode, signing):
    private_pem, _ = signing
    principal = await current_principal(
        make_request(Authorization=f"BEARER {token_for(private_pem)}"))
    assert principal.user_id == RIDER


async def test_an_unreachable_identity_service_is_503_not_401(monkeypatch, signing):
    """401 would tell the user their session expired, and they would sign in again into
    the same failure. 503 says what is actually wrong."""
    monkeypatch.setattr(auth, "get_settings", lambda: Settings(pathayam_security_mode="jwks"))
    auth.reset_jwks_cache()

    async def explode(settings, *, now=None):
        raise httpx.ConnectError("identity service is down")

    monkeypatch.setattr(auth, "fetch_jwks", explode)
    with pytest.raises(ApiError) as caught:
        await current_principal(make_request(Authorization=f"Bearer {token_for(signing[0])}"))
    assert caught.value.status == 503
    auth.reset_jwks_cache()


def test_a_token_with_no_subject_is_rejected(signing):
    private_pem, public_jwks = signing
    with pytest.raises(ApiError) as caught:
        decode_access_token(token_for(private_pem, sub=""), public_jwks, Settings())
    assert caught.value.status == 401


def test_a_subject_that_is_not_a_uuid_is_rejected(signing):
    private_pem, public_jwks = signing
    with pytest.raises(ApiError) as caught:
        decode_access_token(token_for(private_pem, sub="not-a-uuid"), public_jwks, Settings())
    assert caught.value.status == 401


def test_a_token_with_no_roles_claim_yields_an_empty_role_list(signing):
    private_pem, public_jwks = signing
    principal = decode_access_token(token_for(private_pem, roles=None), public_jwks, Settings())
    assert principal.roles == []


async def test_require_admin_in_jwks_mode_reads_the_roles_from_the_token(jwks_mode, signing):
    private_pem, _ = signing
    principal = await require_admin(
        make_request(Authorization=f"Bearer {token_for(private_pem, roles=['ADMIN'])}"))
    assert principal.has_role("admin")

    with pytest.raises(ApiError) as caught:
        await require_admin(make_request(Authorization=f"Bearer {token_for(private_pem)}"))
    assert caught.value.status == 403


async def test_a_failed_jwks_fetch_is_not_cached(monkeypatch, signing):
    """Caching a failure would keep every request failing for five minutes after the
    identity service came back."""
    _, public_jwks = signing
    auth.reset_jwks_cache()
    attempts = {"n": 0}

    def handler(request: httpx.Request) -> httpx.Response:
        attempts["n"] += 1
        return httpx.Response(500 if attempts["n"] == 1 else 200, json=public_jwks)

    transport = httpx.MockTransport(handler)
    original = httpx.AsyncClient

    def patched(*args, **kwargs):
        return original(*args, **{**kwargs, "transport": transport})

    monkeypatch.setattr(httpx, "AsyncClient", patched)
    with pytest.raises(httpx.HTTPStatusError):
        await fetch_jwks(Settings())
    assert await fetch_jwks(Settings()) == public_jwks
    auth.reset_jwks_cache()
