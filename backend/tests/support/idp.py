"""In-memory IdentityProviderAdmin test double that mirrors Keycloak group/role semantics (path-addressed
groups, client permission roles mapped to groups, users in groups). Used only in tests; the real adapter is
exercised against a live Keycloak in tests/integration."""

import secrets
import uuid
from pathlib import Path

from asseta.modules.identity.idp import CreatedUser, GroupMember, RoleGroup


class InMemoryIdp:
    def __init__(self) -> None:
        self.permission_roles: set[str] = set()
        self.groups: dict[str, str] = {}  # path -> id
        self.group_perms: dict[str, set[str]] = {}  # id -> codes
        self.users: dict[str, str] = {}  # subject -> email
        self.memberships: dict[str, set[str]] = {}  # subject -> group paths
        self.disabled: set[str] = set()
        self.deleted: list[str] = []  # subjects deleted, in order
        self.names: dict[str, tuple[str, str]] = {}  # subject -> (first, last)
        self.passwords: dict[str, str] = {}  # subject -> current one-time password
        self.logouts: list[str] = []  # subjects signed out everywhere, in order
        self.reset_emails: list[str] = []  # subjects sent a reset-password e-mail, in order

    def ensure_permission_roles(self, codes: list[str], descriptions: dict[str, str]) -> None:
        self.permission_roles |= set(codes)

    def ensure_group(self, path: str) -> str:
        return self.groups.setdefault(path, str(uuid.uuid4()))

    def set_group_permissions(self, group_id: str, codes: set[str]) -> None:
        unknown = codes - self.permission_roles
        assert not unknown, f"unknown permission roles {unknown}"
        self.group_perms[group_id] = set(codes)

    def list_role_groups(self) -> list[RoleGroup]:
        result = []
        for path, gid in self.groups.items():
            depth = len([p for p in path.split("/") if p])
            if (path.startswith("/platform/") and depth == 2) or (path.startswith("/tenants/") and depth == 3):
                result.append(
                    RoleGroup(gid, path, path.rsplit("/", 1)[-1], frozenset(self.group_perms.get(gid, set())))
                )
        return result

    def create_user(self, email: str, first_name: str, last_name: str) -> CreatedUser:
        subject = str(uuid.uuid4())
        self.users[subject] = email
        self.names[subject] = (first_name, last_name)
        self.passwords[subject] = secrets.token_urlsafe(12)
        return CreatedUser(subject, self.passwords[subject])

    def update_user_name(self, subject: str, first_name: str, last_name: str) -> None:
        self.names[subject] = (first_name, last_name)

    def reset_password(self, subject: str) -> str:
        self.passwords[subject] = secrets.token_urlsafe(12)
        return self.passwords[subject]

    def send_password_reset_email(self, subject: str) -> None:
        self.reset_emails.append(subject)

    def logout_user(self, subject: str) -> None:
        self.logouts.append(subject)

    def enable_user(self, subject: str) -> None:
        self.disabled.discard(subject)

    def add_user_to_group(self, subject: str, group_id: str) -> None:
        path = next(p for p, g in self.groups.items() if g == group_id)
        self.memberships.setdefault(subject, set()).add(path)

    def list_group_members(self, group_id: str) -> list[GroupMember]:
        path = next(p for p, g in self.groups.items() if g == group_id)
        return [
            GroupMember(subject=s, email=self.users.get(s, s), display_name=self.users.get(s, s))
            for s, paths in self.memberships.items()
            if path in paths
        ]

    def remove_user_from_group(self, subject: str, group_id: str) -> None:
        path = next(p for p, g in self.groups.items() if g == group_id)
        self.memberships.get(subject, set()).discard(path)

    def find_user_by_email(self, email: str) -> str | None:
        return next((s for s, e in self.users.items() if e == email), None)

    def user_group_paths(self, subject: str) -> list[str]:
        return sorted(self.memberships.get(subject, set()))

    def disable_user(self, subject: str) -> None:
        if subject in self.users:
            self.disabled.add(subject)

    def delete_user(self, subject: str) -> None:
        self.users.pop(subject, None)
        self.memberships.pop(subject, None)
        self.disabled.discard(subject)
        self.deleted.append(subject)

    def delete_group(self, path: str) -> None:
        gone = {p for p in self.groups if p == path or p.startswith(path.rstrip("/") + "/")}
        for p in gone:
            self.group_perms.pop(self.groups.pop(p), None)
        for paths in self.memberships.values():
            paths -= gone

    def subject_for(self, email: str) -> str:
        return next(s for s, e in self.users.items() if e == email)


class InMemoryObjectStore:
    """Object store test double recording immutable puts; presigned URLs carry an expiry marker."""

    def __init__(self) -> None:
        self.objects: dict[str, tuple[bytes, str, str]] = {}

    def put_immutable(self, key: str, data: bytes, content_type: str, sha256: str) -> None:
        self.objects.setdefault(key, (data, content_type, sha256))

    def put_file(self, key: str, path: Path, content_type: str, sha256: str) -> None:
        self.objects[key] = (path.read_bytes(), content_type, sha256)

    def delete(self, key: str) -> None:
        self.objects.pop(key, None)

    def list_keys(self, prefix: str) -> list[str]:
        return sorted(k for k in self.objects if k.startswith(prefix))

    def get_bytes(self, key: str) -> bytes:
        if key not in self.objects:
            raise KeyError(key)
        return self.objects[key][0]

    def presigned_get(self, key: str, ttl_seconds: int) -> str:
        assert key in self.objects
        return f"https://objects.test/{key}?X-Amz-Expires={ttl_seconds}"
