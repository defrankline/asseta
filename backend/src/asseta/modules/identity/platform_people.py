"""A company's people, seen from the platform console, and the platform's help when one of them cannot sign in
(typically the owner, whom nobody in the company can reset). Every reset needs a written reason, is recorded in the
company's own audit log and is announced to the people who manage the company's access."""

import uuid
from typing import Annotated

from fastapi import APIRouter, Depends, Query, Request
from pydantic import BaseModel, StringConstraints
from sqlalchemy.orm import Session

from asseta.core.audit import AuditService
from asseta.core.db import DbScope, apply_scope, get_session
from asseta.core.errors import ERROR_RESPONSES, BusinessRuleViolation, NotFound
from asseta.core.outbox import OutboxWriter
from asseta.modules.identity.access import (
    MemberDto,
    MemberStatusFilter,
    PasswordResetDto,
    _idp,
    _member,
    _open_roles,
    _require_not_self,
    _require_only_here,
    list_members,
)
from asseta.modules.identity.catalog import PermissionScope as S
from asseta.modules.identity.dependencies import requires
from asseta.modules.identity.idp import IdentityProviderAdmin
from asseta.modules.identity.models import AppUser
from asseta.modules.identity.principal import RequestContext
from asseta.modules.tenancy.models import Tenant

MEMBERS_READ = requires("platform.tenant.member.read", S.PLATFORM, "View a company's people")
PASSWORD_RESET = requires(
    "platform.tenant.member.password_reset", S.PLATFORM, "Reset the password of a company's member"
)
TOPIC = "asseta.identity.access"
EVENT = "MemberPasswordResetByPlatform"

router = APIRouter(prefix="/api/v1/platform/tenants", tags=["platform-tenant-people"], responses=ERROR_RESPONSES)
DbSession = Annotated[Session, Depends(get_session)]


class PlatformResetIn(BaseModel):
    reason: Annotated[str, StringConstraints(min_length=5, max_length=500, strip_whitespace=True)]


class ResetEmailSentDto(BaseModel):
    email: str


def _company(session: Session, tenant_id: uuid.UUID, ctx: RequestContext) -> Tenant:
    tenant = session.get(Tenant, tenant_id)
    if tenant is None:
        raise NotFound("Tenant not found")
    apply_scope(session, DbScope.TENANT, tenant_id, ctx.user_id)  # the company's rows, and its audit log
    return tenant


@router.get("/{tenant_id}/members", response_model=list[MemberDto], operation_id="listPlatformTenantMembers")
def members(
    tenant_id: uuid.UUID,
    session: DbSession,
    ctx: Annotated[RequestContext, Depends(MEMBERS_READ)],
    status: Annotated[MemberStatusFilter, Query()] = MemberStatusFilter.ALL,
) -> list[MemberDto]:
    """The company's people with their roles; INACTIVE ones were deactivated by the company."""
    _company(session, tenant_id, ctx)
    return list_members(session, tenant_id, status)


def _resettable(
    session: Session, request: Request, ctx: RequestContext, tenant_id: uuid.UUID, user_id: uuid.UUID
) -> tuple[AppUser, IdentityProviderAdmin]:
    """An active member whose account belongs to this company alone: never a platform account, never one shared with
    another company, never one's own."""
    _require_not_self(ctx, user_id)
    user = _member(session, tenant_id, user_id)
    if not _open_roles(session, tenant_id, user_id):
        raise BusinessRuleViolation("This person was deactivated by the company", code="MEMBER_INACTIVE")
    idp = _idp(request)
    _require_only_here(idp, user, tenant_id)
    return user, idp


def _record(session: Session, ctx: RequestContext, tenant: Tenant, user: AppUser, *, method: str, reason: str) -> None:
    AuditService(session).record(
        actor=ctx.audit_actor(),
        action="platform.tenant.member_password_reset",
        entity_type="app_user",
        entity_id=user.id,
        tenant_id=tenant.id,
        after={"method": method, "signed_out": method == "TEMPORARY_PASSWORD"},
        reason=reason,
    )
    OutboxWriter(session).emit(
        topic=TOPIC,
        event_type=EVENT,
        key=str(tenant.id),
        payload={
            "user_id": str(user.id),
            "member_name": user.display_name or user.email,
            "method": method,
            "reason": reason,
        },
        tenant_id=tenant.id,
    )


@router.post(
    "/{tenant_id}/members/{user_id}/password-reset-email",
    response_model=ResetEmailSentDto,
    operation_id="emailPlatformTenantMemberPasswordReset",
)
def email_reset_link(
    tenant_id: uuid.UUID,
    user_id: uuid.UUID,
    body: PlatformResetIn,
    request: Request,
    session: DbSession,
    ctx: Annotated[RequestContext, Depends(PASSWORD_RESET)],
) -> ResetEmailSentDto:
    """E-mails the person a link to choose a new password. Nobody sees a password; their current one keeps working
    until they use the link (valid for a day)."""
    tenant = _company(session, tenant_id, ctx)
    user, idp = _resettable(session, request, ctx, tenant_id, user_id)
    idp.send_password_reset_email(user.keycloak_subject)
    _record(session, ctx, tenant, user, method="EMAIL_LINK", reason=body.reason)
    return ResetEmailSentDto(email=user.email)


@router.post(
    "/{tenant_id}/members/{user_id}/reset-password",
    response_model=PasswordResetDto,
    operation_id="resetPlatformTenantMemberPassword",
)
def temporary_password(
    tenant_id: uuid.UUID,
    user_id: uuid.UUID,
    body: PlatformResetIn,
    request: Request,
    session: DbSession,
    ctx: Annotated[RequestContext, Depends(PASSWORD_RESET)],
) -> PasswordResetDto:
    """For someone without a working inbox: a one-time password, shown once, to pass on to them. They are signed out
    everywhere and choose their own password at the next sign-in."""
    tenant = _company(session, tenant_id, ctx)
    user, idp = _resettable(session, request, ctx, tenant_id, user_id)
    password = idp.reset_password(user.keycloak_subject)
    idp.logout_user(user.keycloak_subject)
    _record(session, ctx, tenant, user, method="TEMPORARY_PASSWORD", reason=body.reason)
    return PasswordResetDto(temporary_password=password)
