"""Environment configuration. Everything the service needs comes from here so that
integration week is one variable change, not a search through the source."""
from __future__ import annotations

from functools import lru_cache
from typing import Literal

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    anthropic_api_key: str = ""

    # Fallback provider, used when ANTHROPIC_API_KEY is not set. Groq speaks the OpenAI
    # chat-completions shape; app/llm.py translates.
    groq_api_key: str = ""
    # The free tier caps tokens per day *per model*, so the default is a model with a
    # budget the demo does not exhaust in an afternoon. llama-3.3-70b-versatile answers
    # just as well and is a one-variable swap; llama-3.1-8b-instant is not — it invents
    # tool names that were never offered, which the backend rejects outright.
    groq_model: str = "openai/gpt-oss-120b"
    groq_base_url: str = "https://api.groq.com/openai/v1"
    groq_timeout_seconds: float = 120.0
    groq_max_tokens: int = 4096
    # Ceiling on the wait after every key came back rate limited. Groq's `retry-after` is
    # honoured when it is shorter; a longer one is capped, because a chat request that
    # sits for a minute has already failed as far as the user is concerned.
    groq_retry_pause_seconds: float = 4.0
    # Passes over the key list. The first costs nothing; each later one waits first.
    groq_retry_passes: int = 3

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
