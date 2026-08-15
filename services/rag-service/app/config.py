"""Environment configuration. Everything the service needs comes from here so that
integration week is one variable change, not a search through the source."""
from __future__ import annotations

from functools import lru_cache
from typing import Literal

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    anthropic_api_key: str = ""
    rag_database_url: str = "postgresql+psycopg://pathayam_rag:pathayam_rag@localhost:5432/pathayam_rag"

    pathayam_security_mode: Literal["jwks", "dev"] = "jwks"
    jwks_uri: str = "http://localhost:8081/auth/.well-known/jwks.json"
    jwt_issuer: str = "pathayam-identity"
    jwt_audience: str = "pathayam"

    # The mock during development, the API gateway after integration.
    backend_base_url: str = "http://localhost:8090"
    backend_timeout_seconds: float = 5.0

    rag_rate_limit_per_minute: int = 20
    corpus_dir: str = "corpus"


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    return Settings()
