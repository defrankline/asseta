#!/usr/bin/env bash
# Idempotent: let the web console sign in at every name the site serves (DOMAIN + DOMAIN_ALIASES). The realm file
# (infra/keycloak/realm-asseta.json) only sets the console's addresses when the realm is first imported; after a
# domain change the live `asseta-web` client must learn the new ones or sign-in stops with "Invalid redirect uri".
# Existing addresses are kept, so a browser still on an old name keeps working until it is redirected.
#
# Usage (on the server, from /home/asseta, after the deploy that added the names): scripts/keycloak-web-urls.sh
# DRY_RUN=1 prints the addresses it would set and changes nothing.
set -Eeuo pipefail

LOG_TAG=keycloak-web-urls
# shellcheck source-path=SCRIPTDIR source=lib/live-common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib/live-common.sh"
cd "$REPO_ROOT"
require_env_file
require_cmd python3

# shellcheck disable=SC2046  # DOMAIN_ALIASES is a space-separated list
names="$(printf '%s\n' "$(cfg DOMAIN mzalendoinvestment.com)" $(cfg DOMAIN_ALIASES "") | awk 'NF && !seen[$0]++' | tr '\n' ' ')"
log "Console addresses to allow: $names"

# Runs kcadm inside the keycloak container, signed in with the container's own bootstrap admin (never echoed).
# shellcheck disable=SC2016  # expands inside the container, on purpose
kcadm() {
  compose exec -T keycloak bash -c '
    set -euo pipefail
    C="$(mktemp /tmp/kcadm.XXXXXX)"; trap "rm -f \"$C\"" EXIT
    /opt/keycloak/bin/kcadm.sh config credentials --config "$C" --server http://localhost:8080/auth --realm master \
      --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null
    /opt/keycloak/bin/kcadm.sh "$@" --config "$C" -r asseta
  ' kcadm "$@"
}

id="$(kcadm get clients -q clientId=asseta-web --fields id --format csv --noquotes </dev/null | tr -d '\r')"
[[ -n "$id" ]] || fail "The asseta-web client was not found in the asseta realm"

tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT
kcadm get "clients/$id" </dev/null | NAMES="$names" python3 -c '
import json, os, sys
client = json.load(sys.stdin)
names = os.environ["NAMES"].split()
def merged(existing, extra):
    out = []
    for value in list(existing) + extra:
        if value and value not in out:
            out.append(value)
    return out
attributes = client.get("attributes") or {}
logout = [v for v in attributes.get("post.logout.redirect.uris", "").split("##") if v]
# The whole client goes back (a PUT), with only these three settings changed.
client["redirectUris"] = merged(client.get("redirectUris") or [], [f"https://{n}/*" for n in names])
client["webOrigins"] = merged(client.get("webOrigins") or [], [f"https://{n}" for n in names])
attributes["post.logout.redirect.uris"] = "##".join(merged(logout, [f"https://{n}/*" for n in names]))
client["attributes"] = attributes
json.dump(client, sys.stdout)
' >"$tmp"
if [[ "${DRY_RUN:-0}" == "1" ]]; then
  python3 -c 'import json,sys; c=json.load(open(sys.argv[1])); print(json.dumps({k: c[k] for k in ("redirectUris", "webOrigins")}, indent=2)); print(c["attributes"]["post.logout.redirect.uris"])' "$tmp"
  log "DRY_RUN=1: nothing changed"
  exit 0
fi
kcadm update "clients/$id" -f - <"$tmp"

kcadm get "clients/$id" --fields redirectUris,webOrigins </dev/null
log "asseta-web now allows the addresses above (earlier ones kept)."
