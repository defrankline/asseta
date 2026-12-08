"""The API accepts tokens from every public address of the one Keycloak (new domain and the old one), no other."""

import pytest

from asseta.core.config import Settings
from asseta.core.errors import NotAuthenticated
from asseta.modules.identity.tokens import OidcTokenVerifier
from tests.support.tokens import AUDIENCE, StaticKeyProvider, TokenFactory


def test_alias_urls_become_accepted_issuers() -> None:
    settings = Settings(
        keycloak_public_url="https://mzalendoinvestment.com/auth",
        keycloak_alias_public_urls="https://asseta.co.tz/auth, https://mzalendoinvestment.co.tz/auth/ "
        "https://mzalendoinvestment.com/auth",
    )
    assert settings.issuer == "https://mzalendoinvestment.com/auth/realms/asseta"
    assert settings.accepted_issuers == [
        "https://mzalendoinvestment.com/auth/realms/asseta",
        "https://asseta.co.tz/auth/realms/asseta",
        "https://mzalendoinvestment.co.tz/auth/realms/asseta",
    ]


def test_no_alias_urls_means_one_issuer() -> None:
    settings = Settings(keycloak_public_url="https://mzalendoinvestment.com/auth", keycloak_alias_public_urls="")
    assert settings.accepted_issuers == ["https://mzalendoinvestment.com/auth/realms/asseta"]


def test_verifier_accepts_each_listed_issuer_and_rejects_others() -> None:
    tokens = TokenFactory()
    new, old = "https://mzalendoinvestment.com/auth/realms/asseta", "https://asseta.co.tz/auth/realms/asseta"
    verifier = OidcTokenVerifier(StaticKeyProvider(tokens.public_key), [new, old], AUDIENCE)
    for issuer in (new, old):
        assert verifier.verify(tokens.mint("u1", [], issuer=issuer)).subject == "u1"
    with pytest.raises(NotAuthenticated):
        verifier.verify(tokens.mint("u1", [], issuer="https://evil.example/auth/realms/asseta"))
