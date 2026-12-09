"""The platform helps a company member who cannot sign in (typically the owner): reset e-mail or one-time password,
with a reason, recorded in the company's audit log and announced to whoever manages the company's access."""

from typing import Any

from tests.support.api import Actor, Api
from tests.support.notify import drain, member, platform_owner, sql, user_id

ACCESS = "/api/v1/tenant/access/members"
REASON = {"reason": "Owner phoned on 9 Dec: forgot the password"}


def _people(tid: str) -> str:
    return f"/api/v1/platform/tenants/{tid}/members"


def _by_email(rows: list[dict[str, Any]]) -> dict[str, dict[str, Any]]:
    return {str(m["email"]): m for m in rows}


def test_platform_lists_people_and_resets_the_owner(api: Api) -> None:
    platform = platform_owner(api)
    a = api.onboard("Helped Co", price="1")
    tid, owner = a["tenant"]["id"], a["owner"]
    email = str(a["owner_email"])
    admin = member(api, tid, "owner", "second-owner")  # also manages access: told about the reset
    people = platform.get(_people(tid))
    assert people.status_code == 200, people.text
    row = _by_email(people.json())[email]
    assert row["status"] == "ACTIVE" and [r["role_key"] for r in row["roles"]] == ["owner"]
    sub = api.idp.subject_for(email)

    # E-mailed link: nobody sees a password; the current one keeps working, so nobody is signed out.
    sent = platform.post(f"{_people(tid)}/{row['user_id']}/password-reset-email", REASON)
    assert sent.status_code == 200, sent.text
    assert sent.json() == {"email": email}
    assert api.idp.reset_emails == [sub] and api.idp.logouts == []

    # One-time password: shown once, the owner is signed out everywhere.
    temp = platform.post(f"{_people(tid)}/{row['user_id']}/reset-password", REASON)
    assert temp.status_code == 200, temp.text
    assert temp.json()["temporary_password"] == api.idp.passwords[sub]
    assert api.idp.logouts == [sub]

    # In the company's own audit log, with the reason.
    audit = sql(
        "SELECT after->>'method', reason FROM audit_event WHERE tenant_id = :t"
        " AND action = 'platform.tenant.member_password_reset' ORDER BY occurred_at",
        t=tid,
    )
    assert [r[0] for r in audit] == ["EMAIL_LINK", "TEMPORARY_PASSWORD"]
    assert all(r[1] == REASON["reason"] for r in audit)

    # Whoever manages the company's access is told (in the app and by e-mail).
    drain(api)
    for who in (owner, admin):
        got = sql(
            "SELECT title, body FROM notification WHERE tenant_id = :t AND recipient_user_id = :u"
            " AND notification_type = 'MEMBER_PASSWORD_RESET_BY_PLATFORM' ORDER BY created_at",
            t=tid,
            u=user_id(who.subject),
        )
        assert len(got) == 2 and "forgot the password" in got[0][1]
    emails = sql(
        "SELECT count(*) FROM notification_delivery WHERE channel = 'EMAIL'"
        " AND notification_type = 'MEMBER_PASSWORD_RESET_BY_PLATFORM'"
    )
    assert emails[0][0] >= 4


def test_platform_reset_guards(api: Api) -> None:
    platform = platform_owner(api)
    a = api.onboard("Guarded Co", price="1")
    tid, owner = a["tenant"]["id"], a["owner"]
    owner_id = _by_email(platform.get(_people(tid)).json())[str(a["owner_email"])]["user_id"]

    # A reason is required.
    assert platform.post(f"{_people(tid)}/{owner_id}/reset-password", {"reason": ""}).status_code == 422

    # Read-only platform staff see the people but cannot reset; a company's own staff cannot use these routes.
    auditor = Actor(api, "people-auditor", ["/platform/platform-auditor"], email="aud@asseta.local")
    assert auditor.get(_people(tid)).status_code == 200
    assert auditor.post(f"{_people(tid)}/{owner_id}/reset-password", REASON).status_code == 403
    assert owner.get(_people(tid)).status_code == 403

    # Someone who also belongs to another company is not reset from one company's page.
    b = api.onboard("Other Co", price="1")
    shared = owner.post(
        ACCESS, {"email": str(b["owner_email"]), "first_name": "S", "last_name": "H", "role_key": "accountant"}
    ).json()["user_id"]
    used = platform.post(f"{_people(tid)}/{shared}/password-reset-email", REASON)
    assert used.json()["error"]["code"] == "ACCOUNT_USED_ELSEWHERE"

    # Someone the company deactivated is not reset; an unknown company or person is not found.
    sup = owner.post(
        ACCESS, {"email": "sup@guarded.example.com", "first_name": "S", "last_name": "P", "role_key": "supervisor"}
    ).json()["user_id"]
    owner.post(f"{ACCESS}/{sup}/deactivate")
    gone = platform.post(f"{_people(tid)}/{sup}/reset-password", REASON)
    assert gone.json()["error"]["code"] == "MEMBER_INACTIVE"
    assert _by_email(platform.get(_people(tid)).json())["sup@guarded.example.com"]["status"] == "INACTIVE"
    unknown = "00000000-0000-0000-0000-000000000001"
    assert platform.get(_people(unknown)).status_code == 404
    assert platform.post(f"{_people(b['tenant']['id'])}/{owner_id}/reset-password", REASON).status_code == 404
    assert api.idp.reset_emails == [] and api.idp.logouts == [api.idp.subject_for("sup@guarded.example.com")]
