# Live deployment: https://mzalendoinvestment.com on the shared server

Audience: the platform owner deploying Asseta to the shared Linux server that already runs bnbtracker the same way.
Related: [operating runbook](operating-runbook.md) (services, upgrades, backup/restore, incidents),
[security](security.md), [GPS commissioning](gps-hardware.md).

## 1. How it fits on the shared server

| Piece | Where | Notes |
|---|---|---|
| Code | `/home/asseta` (git clone of `main`) | `scripts/deploy-live.sh` fetches `origin/main` and accepts incoming changes |
| Secrets | `/home/asseta/.env.production` (mode 600) | written by `scripts/generate-production-secrets.sh`; never in git or in backups |
| Console | `/var/www/html/mzalendoinvestment.com/releases/<tag>` + `current` symlink | static files served by host nginx; the 2 newest releases are kept |
| nginx site | `/etc/nginx/sites-available/mzalendoinvestment.com.conf` (+ `sites-enabled` link), or `/etc/nginx/conf.d/mzalendoinvestment.com.conf` | rendered from `deploy/nginx/host-{http-only,ssl}.conf.template`; other sites' files are never touched |
| Certificates | `/etc/letsencrypt/live/mzalendoinvestment.com/` (one certificate for every name, §1.1) | host certbot, webroot `/var/www/html/mzalendoinvestment.com/certbot` |
| Docker stack | `compose.prod.yaml`, project `asseta`, images `asseta/*` | volumes `asseta_pgdata`, `asseta_kafkadata`, `asseta_miniodata`, `asseta_traccardata`, `asseta_redisdata` |
| Deploy state | `/home/asseta/.deploy/state.env` | current/previous image tag, trusted proxy address (not secret) |
| Backups | `/home/asseta/backups/<UTC timestamp>/` | `scripts/backup-live.sh`, 7 days kept |

Ports (all `127.0.0.1` only; bnbtracker uses 5010):

| Port | Service | Reached by |
|---|---|---|
| 5020 | API (`/api/`, WebSocket `/api/v1/ws`) | host nginx |
| 5021 | Keycloak (`/auth/`) | host nginx; admin console via SSH tunnel |
| 5022 | MinIO S3 API (presigned evidence GETs `/asseta-evidence/`) | host nginx |
| 5023 | Traccar web UI | SSH tunnel only |
| 5024 | MLflow UI (only with `ENABLE_MLFLOW=1`) | SSH tunnel only |
| 5055 | Traccar OsmAnd device port | `127.0.0.1` by default; `0.0.0.0` only with `TRACCAR_PUBLIC_DEVICE_PORTS=1` (§8) |

Postgres, Redis, Kafka and the MinIO console are not published at all. Public URLs: console
`https://mzalendoinvestment.com`, API `https://mzalendoinvestment.com/api/v1`, OIDC issuer
`https://mzalendoinvestment.com/auth/realms/asseta`.

### 1.1 Domains

The platform was renamed from Asseta to Mzalendo Investment in December 2026. `DOMAIN` is the main name;
`DOMAIN_ALIASES` lists the others the same site answers on: `www.mzalendoinvestment.com`,
`mzalendoinvestment.co.tz`, `www.mzalendoinvestment.co.tz` and the former `asseta.co.tz`.

* nginx serves `/api/`, `/auth/` and evidence on every name, and redirects console pages (and `/privacy`,
  `/account-deletion`) to `DOMAIN`.
* One Let's Encrypt certificate (`CERT_NAME`, default `DOMAIN`) carries every name that resolves. A name added to
  `DOMAIN_ALIASES` later is added to it by the next deploy (`--expand`, no downtime).
* Keycloak has no fixed hostname (`KC_HOSTNAME_STRICT=false`): it signs each token under the name it was reached at.
  The API accepts `ASSETA_PUBLIC_KEYCLOAK_URL` plus every `ASSETA_KEYCLOAK_ALIAS_PUBLIC_URLS` entry as issuer, so phones
  on builds made before the rename keep signing in at `https://asseta.co.tz`. Keep `asseta.co.tz` (DNS, alias,
  domain renewal) until every phone runs a build that uses the new domain.
* After adding a name, run `scripts/keycloak-web-urls.sh` once (`DRY_RUN=1` first) so the web console's Keycloak
  client accepts sign-ins coming back to it.
* The realm keeps its internal name `asseta` (it is in every issuer URL; renaming it would sign everyone out), and so
  do the Docker project, volumes, database and app IDs. None of them is shown to users.

Memory: the stack's limits add up to more than 8 GB, but they are ceilings, not reservations. The idle stack used
about 3.1 GB in the pre-release rehearsal (Keycloak ~600 MB, MLflow ~640 MB, Kafka ~390 MB, API ~260 MB, each
worker 60-220 MB); expect more under load. Check with `docker stats --no-stream` after the first deploy, and leave
room for bnbtracker.

## 2. Prerequisites (once)

* Docker Engine with the Compose v2 plugin (`docker compose version`), nginx and certbot on the host (already there
  for bnbtracker), `git`, `curl`, `rsync` (only for off-host backups).
* The deploying user (for example `asseta`) can run `docker` (member of the `docker` group) and `sudo` (for nginx,
  certbot and `/var/www/html`).
* DNS: an `A` record (and `AAAA` if the server has IPv6) for `DOMAIN` and each `DOMAIN_ALIASES` name pointing at
  the server. Check with `getent hosts mzalendoinvestment.com`. Let's Encrypt fails until `DOMAIN` resolves; an
  alias that does not resolve yet is left out of the certificate (the deploy warns).
* Firewall: 80 and 443 open (they already are for bnbtracker). Nothing else for now.
* At least 10 GB free disk (the deploy checks; `MIN_FREE_DISK_GB`).

## 3. First deploy

1. **Clone with a read-only deploy key** (GitHub → repository → Settings → Deploy keys):
   ```bash
   sudo mkdir -p /home/asseta && sudo chown "$USER": /home/asseta
   ssh-keygen -t ed25519 -f ~/.ssh/asseta_deploy -N "" -C "asseta deploy key"   # add the .pub as a deploy key
   cat >> ~/.ssh/config <<'EOF'
   Host github-asseta
     HostName github.com
     User git
     IdentityFile ~/.ssh/asseta_deploy
     IdentitiesOnly yes
   EOF
   git clone github-asseta:<owner>/asseta.git /home/asseta
   cd /home/asseta
   ```
2. **Generate the secrets** (prints only the key names, never the values):
   ```bash
   scripts/generate-production-secrets.sh          # writes .env.production, mode 600; refuses to overwrite
   ```
3. **Fill in the external values** in `.env.production`: `LETSENCRYPT_EMAIL` (required). Optional now, required
   before you rely on them: SMTP (`ASSETA_EMAIL_*`), NextSMS (`ASSETA_NEXTSMS_*` + `ASSETA_SMS_PROVIDER=nextsms`),
   FCM/APNs (`ASSETA_PUSH_*`). Until set, those channels log to the console and send nothing. Values with spaces
   or `<>` go in double quotes; values containing `$` in single quotes. Keep an encrypted copy of the finished file
   off the server (password manager): it is the only copy of the database and Keycloak secrets.
4. **Deploy:**
   ```bash
   scripts/deploy-live.sh
   ```
   Preflight checks (fails before changing anything): required commands, Docker Compose v2, `.env.production`
   present with no `CHANGE_ME`, free disk, ports 5020-5024 and 5055 not used by anything but this project, and a
   DNS check (warning only). Then it builds the images (`asseta/api:<sha>-<timestamp>`), builds the console into
   a new release directory, installs the HTTP site, obtains the certificate, switches to the HTTPS site, starts
   the data services, runs `migrate`, starts api + workers, waits for `/api/v1/health/ready`, activates the
   console and cleans up. The first run takes 10-20 minutes (image builds, Keycloak's first start and realm
   import).
5. **Create the first platform owner** (production has no demo data and no users):
   ```bash
   scripts/create-platform-owner.sh you@example.com "First" "Last"
   ```
   It prints a temporary password once, to your terminal only. Run it from an interactive SSH session.
6. **Sign in** at https://mzalendoinvestment.com with that e-mail and the temporary password. Keycloak asks for a new
   password and for an authenticator app (TOTP); pass `--no-totp` to the script to skip the second.
7. **Set up backups** (§6) and check §7 (health) once.

## 4. Updating

Push to `main`, then on the server:
```bash
cd /home/asseta && scripts/deploy-live.sh
```
The deploy never runs `docker compose down` and never removes a volume. Data services (Postgres, Keycloak, Kafka,
Redis, MinIO, MLflow) are `up -d`'d, which is a no-op when their configuration is unchanged. Only the app image is
rebuilt. `migrate` runs before the new api and workers replace the old ones, so a failed migration leaves the
running version untouched. The console switches to the new release only after the API is ready. Back up first
(`scripts/backup-live.sh`) before a release with migrations.

Configuration-only change (for example SMTP credentials): edit `.env.production` and run `scripts/deploy-live.sh`
again. Compose recreates only the services whose environment changed.

## 5. Rolling back

```bash
scripts/deploy-live.sh status            # current and previous tag
scripts/deploy-live.sh rollback          # api + workers + console back to the previous tag
scripts/deploy-live.sh rollback <tag>    # a specific kept tag (docker image ls asseta/api)
```
The 2 newest app images and console releases are kept. A rollback does **not** revert database migrations. Roll
back only between releases without new migrations. Otherwise restore the pre-upgrade backup (§6,
[runbook §4](operating-runbook.md#4-upgrades-and-migrations)).

Console only (for example a broken UI build with a good API):
```bash
ls -1t /var/www/html/mzalendoinvestment.com/releases/
sudo ln -sfn /var/www/html/mzalendoinvestment.com/releases/<tag> /var/www/html/mzalendoinvestment.com/current
```

## 6. Backups

```bash
scripts/backup-live.sh                   # -> /home/asseta/backups/<UTC timestamp>/
```
It contains `pg_dump -Fc` of `asseta`, `keycloak` and `mlflow`, the alembic version, a Keycloak realm config
record, and a MinIO mirror of `asseta-evidence` and `asseta-mlflow` taken after the dumps. A `MANIFEST` and
`SHA256SUMS` are included. These are the same commands the backup/restore drill verified
([runbook §6](operating-runbook.md#6-backup-and-restore-production-procedure)). Backups older than
`BACKUP_RETENTION_DAYS` (default **30**; it was 7) are deleted. Set `BACKUP_REMOTE=user@host:/path`: each backup is
copied off the server with rsync and the copy is then verified by checksum (any difference fails the run), and make
the target encrypted storage. If `BACKUP_REMOTE` is unset the script prints a loud warning on every run: the only
copy is on this server.

Daily at 02:15 (`crontab -e` as the deploying user):
```cron
15 2 * * * cd /home/asseta && scripts/backup-live.sh >> /home/asseta/backups/backup.log 2>&1
```

Restore (destructive; asks twice and offers a safety backup first):
```bash
scripts/restore-live.sh /home/asseta/backups/<UTC timestamp>
```
It stops the writers, recreates and restores the three databases, mirrors the objects back, then starts Keycloak,
`migrate`, api and workers. Traccar starts last. Then verify as in
[runbook §6.2](operating-runbook.md#62-restore-order-matters) step 5.

## 7. Health and logs

```bash
scripts/deploy-live.sh status                                   # tag, containers, readiness
curl -s http://127.0.0.1:5020/api/v1/health/ready               # every dependency "ok"
curl -sI https://mzalendoinvestment.com/ | head -n 1
curl -s https://mzalendoinvestment.com/auth/realms/asseta/.well-known/openid-configuration | grep -o '"issuer":"[^"]*"'
scripts/compose-live.sh ps
scripts/compose-live.sh logs -f --tail=200 api                  # also: keycloak, notification-worker, traccar ...
sudo tail -f /var/log/nginx/error.log                           # 429s are logged as "limiting requests"
```
`scripts/compose-live.sh` is `docker compose` with this deployment's files, project, env and image tag. Use it
for every manual command so nothing drifts. It refuses `down -v`.

Operator UIs, never public, through an SSH tunnel from your laptop:
```bash
ssh -L 5021:127.0.0.1:5021 -L 5023:127.0.0.1:5023 -L 5024:127.0.0.1:5024 <user>@<server>
# Keycloak admin console: http://localhost:5021/auth/admin/  (user KEYCLOAK_ADMIN_USER from .env.production)
# Traccar: http://localhost:5023                            MLflow: http://localhost:5024
```
`/auth/admin/` and the `master` realm are blocked on the public site. To allow fixed office IPs instead, set
`KEYCLOAK_ADMIN_ALLOW_IPS="203.0.113.10"` and deploy again. Keycloak 26 marks the bootstrap admin as temporary.
After the first sign-in to the admin console, create a permanent admin in the `master` realm. If you then
delete the bootstrap admin, update `KEYCLOAK_ADMIN_USER`/`KEYCLOAK_ADMIN_PASSWORD` to the new admin, because
`create-platform-owner.sh` and the backup's realm export use them.

**Traccar UI first use:** the first account registered in Traccar becomes its administrator. Open the tunnel and
register your admin account right after the first deploy, then disable registration (Settings → Server →
uncheck *Registration*).

Keycloak e-mails (forgot password, verify e-mail) use the app's SMTP account: with `ASSETA_EMAIL_PROVIDER=smtp`,
`scripts/deploy-live.sh` writes `ASSETA_EMAIL_*` into the `asseta` realm's mail settings on every deploy (the
password goes through stdin to `kcadm.sh` inside the container). A change made by hand in the admin console is
overwritten at the next deploy; change `.env.production` instead. With `console` the realm is left unchanged.

Mail service: Brevo (`smtp-relay.brevo.com`, port 587, `starttls`). The sending domain `mzalendoinvestment.com`
must carry Brevo's DKIM record, an SPF record that includes `spf.brevo.com`, and a DMARC record, or mail lands in
spam.

### Keycloak admin console (through an SSH tunnel)

The admin console and the `master` realm are blocked publicly. Run once after the first deploy:
```bash
scripts/keycloak-admin-tunnel.sh          # serves the master realm at http://localhost:5021/auth
```
then from your computer `ssh -L 5021:127.0.0.1:5021 root@<server>` and open http://localhost:5021/auth/admin/.
Without it the console shows "Timeout when waiting for 3rd party check iframe message". Sign in with
`KEYCLOAK_ADMIN_USER` / `KEYCLOAK_ADMIN_PASSWORD` from `.env.production`, create a permanent admin in the master
realm (Users → Create user → Credentials → Role mapping: `admin`), sign in as it, then delete the temporary
bootstrap admin.

### MLflow (optional)

Off by default (`ENABLE_MLFLOW=0`) to save ~1.4 GB of RAM on the shared server: model training and governance
keep working and record every run in the database. Set `ENABLE_MLFLOW=1` in `.env.production` and run
`scripts/deploy-live.sh` to start it (UI through the tunnel on 5024); set it back to 0 to stop it again (its
database and bucket are kept). Backups include MLflow only once it has been enabled.

## 8. GPS trackers (when the first device is commissioned)

Traccar's OsmAnd port 5055 is bound to `127.0.0.1` by default. To accept devices from the internet:
1. Set `TRACCAR_PUBLIC_DEVICE_PORTS=1` in `.env.production` and run `scripts/deploy-live.sh`. Traccar then
   publishes 5055 on `0.0.0.0`.
2. Open only that port: `sudo ufw allow 5055/tcp` (or the provider's security group). Docker-published ports
   bypass ufw's default rules on many setups, so also check reachability from outside with `nc -vz <server> 5055`
   and close it again if you turn the flag back off.
3. Other protocols (Teltonika 5027, GT06 5023 inside the container, ...): create `compose.prod.local.yaml`
   (gitignored; the scripts pick it up automatically). Choose a host port that is not 5020-5024:
   ```yaml
   services:
     traccar:
       ports: ["0.0.0.0:5027:5027"]
   ```
   Open that port in the firewall.
4. Production registers each device in Traccar explicitly (`TRACCAR_REGISTER_UNKNOWN=false`, DEC-017). Follow
   [gps-hardware.md](gps-hardware.md).

The Traccar web UI (5023) is never public.

## 9. Push key files

FCM service-account JSON and the APNs `.p8` key are files, not variables. Put them in `/home/asseta/secrets/`
(mode 600, outside git) and mount them in `compose.prod.local.yaml`:
```yaml
services:
  notification-worker:
    volumes:
      - /home/asseta/secrets/fcm.json:/run/secrets/fcm.json:ro
      - /home/asseta/secrets/apns.p8:/run/secrets/apns.p8:ro
```
Then set `ASSETA_PUSH_FCM_SERVICE_ACCOUNT_FILE=/run/secrets/fcm.json`, `ASSETA_PUSH_APNS_KEY_FILE=/run/secrets/apns.p8`
and the providers (`fcm`, `apns`) in `.env.production`, and deploy.

## 10. Mobile apps and other clients

Production builds of the mobile apps point at API `https://mzalendoinvestment.com` and issuer
`https://mzalendoinvestment.com/auth/realms/asseta` (note the `/auth` path; iOS `ASSETA_OIDC_ISSUER`, Android
`asseta.release.keycloakIssuer`). Builds made before the rename use `https://asseta.co.tz`; they keep working while
that name stays in `DOMAIN_ALIASES` and `ASSETA_KEYCLOAK_ALIAS_PUBLIC_URLS` (§1.1).
The realm's `asseta-mobile` client already allows the app redirect schemes.

## 11. What the templates enforce (reference)

* Static console: `/assets/*` (hashed) cached for a year; `index.html` and other files `no-cache`; SPA fallback.
* `/api/` → `127.0.0.1:5020`, with `/api/v1/ws` upgraded to WebSocket (120 s read timeout).
* Rate limits per client IP (F-5): `/api/` 30 r/s with a burst of 150. Report exports, ML training, invoice
  generation and test sends get an extra 1 r/s, burst 10. Gateway ingest 50 r/s. Keycloak 10 r/s, burst 40.
  Evidence 20 r/s, burst 100. Excess gets 429 `RATE_LIMITED` in the API's JSON envelope. Bodies over 11 MiB get
  413 `PAYLOAD_TOO_LARGE` (F-6). All zone and map names are prefixed `asseta_`, and `limit_req_status` is set per
  server, so other sites keep their own settings.
* The API trusts `X-Forwarded-For`/`-Proto` only from the Docker bridge gateway, which is how host nginx reaches
  the published port (`FORWARDED_ALLOW_IPS`, detected at deploy time). nginx overwrites `X-Forwarded-For`, so
  clients cannot spoof their address. Keycloak trusts the same address (`KC_PROXY_TRUSTED_ADDRESSES`).
* Presigned evidence URLs are signed for `https://mzalendoinvestment.com` (`ASSETA_S3_PUBLIC_ENDPOINT`). nginx proxies
  only `GET`/`HEAD` on `/asseta-evidence/` to MinIO and passes the client's `Host` unchanged, which the SigV4
  signature covers. The MLflow bucket is not exposed.
* Headers: HSTS (1 year, subdomains), `nosniff`, `SAMEORIGIN`, `strict-origin-when-cross-origin`, a
  `Permissions-Policy`, and a CSP for the console that allows MapLibre (blob workers, the origins in
  `NGINX_MAP_CSP_ORIGINS`) and the same-origin Keycloak silent-SSO iframe. Keycloak's own pages keep Keycloak's
  CSP. If you change `VITE_MAP_STYLE_URL` to another tile provider, add its origins to `NGINX_MAP_CSP_ORIGINS`.

## 12. Demo tenant data

`scripts/seed-demo-tenant.sh` fills ONE existing, real tenant with demo data so you can show the product to that
client, and keeps its simulated fleet live during the demo. It defaults to **Wambura & Sons Ltd** (registration
number `2026/10/0001`). `--registration-number`, `--tenant-name` and `--slug` select another tenant.

```bash
cd /home/asseta
scripts/seed-demo-tenant.sh status --quick          # platform-level check, no change
scripts/seed-demo-tenant.sh seed                     # once; --region dodoma|arusha|mwanza (default dar-es-salaam)
scripts/seed-demo-tenant.sh field --dry-run          # prints the field history it would play (sends nothing)
scripts/seed-demo-tenant.sh field                    # once: the supervisor's recent field work (see below)
scripts/seed-demo-tenant.sh field --reset-demo-password   # if Keycloak refuses the demo supervisor (password changed
                                                     # since seed): new generated password, saved to the credentials file
scripts/seed-demo-tenant.sh feed --minutes 90        # start ~5 min before the demo; Ctrl-C stops cleanly
scripts/seed-demo-tenant.sh status                   # counts the tenant's data incl. field activity (short mandate)
```
For a feed that outlives your SSH session:
`nohup scripts/seed-demo-tenant.sh feed --minutes 120 >> .deploy/demo-feed.log 2>&1 &`. Stop it early with
`pkill -INT -f 'demo_tenant_live.py feed'` (or Ctrl-C in the foreground). The machines are parked with the engine
off either way. Only one feed per tenant can run (lock file next to the state file).

**How it acts on the tenant.** The script never signs in as, reads or changes any existing user (the owner keeps
their account and password). It creates a throwaway platform user in `/platform/platform-owner` and a throwaway
Keycloak client, grants a **managed-service mandate** (DEC-018) for today and tomorrow, assigns that user the
tenant's `owner` role under it, does the work, then ends the mandate and deletes the user and client in a
`finally`. The client sees the mandate (consent reference "Platform owner demo setup", or `--consent-reference`)
and every action under it on its **Managed service** page and in the audit log. `status` (without `--quick`) and
`retire` open and end such a mandate too, and so does `field` to issue the supervisor's cash float. Keycloak admin access uses `KEYCLOAK_ADMIN_USER`/`KEYCLOAK_ADMIN_PASSWORD`
from `.env.production` (a master-realm admin that signs in with a password, as for `create-platform-owner.sh`). The script refuses if the tenant already has an open mandate, is not
VERIFIED with an ACTIVE subscription and FULL access, already has machines, or if the demo e-mails already exist.

**What `seed` creates** (refuses on a tenant that already has machines):
* 7 machines in a Dar es Salaam operating area: excavators EX-01 (CAT 320D2) and EX-02 (Komatsu PC210), wheel
  loader WL-01 (CAT 950GC), tipper TP-01 (Howo 371), motor grader GR-01 (CAT 140K), roller RL-01 (Bomag BW 213)
  and tipper TP-02, which is deliberately **untracked** (the map shows it with no position).
* 3 job sites (road works, quarry, plant yard) with an allowed-area geofence each, bound to that site's machines.
* 6 simulated trackers (tracker model "Simulated OsmAnd demo simulator", created once on the platform), 4 hours of
  GPS history (never before today 00:05 UTC), operators on every tracked machine, a supervisor on the working ones.
* 3 customers, an hourly rate card per machine type, 5 expense categories, and two demo accounts:
  `supervisor.wambura@demo.asseta.co.tz` (field app) and `accountant.wambura@demo.asseta.co.tz`. `demo.asseta.co.tz`
  has no mail server, so nothing is ever delivered; `--demo-domain` changes it (do not use a domain where real people
  receive mail).
* No machine has a starting reading yet: `field` (below) gives three of them their opening reports; TP-01 keeps none,
  so its first report can be made live (an opening report) with the supervisor account during the demo.

**What `field` adds** (run once, after `seed`). It plays a recent field history **as the demo supervisor**, through
the offline sync protocol the phones use: it registers a device session (`demo-wambura-phone`), uploads evidence
with the resumable blob upload, and sends the work as `POST /api/v1/sync/push` operations. So the server applies
every rule exactly as for a real phone: meter validation and exceptions, phone GPS vs tracker comparison, the
tenant's expense policy, cash custody and the audit trail (the actor is the supervisor).
* Hours sales: a cash order (`HOURS_PURCHASE`) per working machine, sized to cover the work reported below.
* Machine reports (ADR-008) on WL-01, EX-01 and EX-02: an opening report first (a DAILY `METER_CAPTURE`, then
  `MACHINE_REPORT` with `capture_id`, `opening: true`, `lines: []`), then one end-of-day report per past working day
  (customer hours plus an IDLE_ON_SITE line for standby time). The office part (the supervisor's float, verifying the
  customers' cash, approving reports between push rounds, since only one report per machine can wait) runs under one
  temporary mandate. WL-01 ends with everything approved; the last report of EX-01 and EX-02 is left waiting for
  approval, and today's work on them is not reported, so it can be reported live.
* Fuel: one PURCHASE of 600 L into stock and an ISSUE to each of the three machines at TZS 3,200/L with the meter.
* Cash: a TZS 500,000 float, the customers' cash for their hours and a TZS 1,200,000 handover
  left unverified (CLAIMED) for the accountant. Four small cash expenses (lubricants, tyre repair, hydraulic hose,
  lunch allowance) with a GPS fix. Receipts and approvals follow the tenant's expense policy: with the default
  policy every expense needs a receipt (a generated placeholder image of the amount is uploaded) and none is
  auto-approved; with an auto-approve limit, the allowance is kept under it and the hose purchase above it.
* Meter photos are generated placeholder images of the digits, not camera photos. When the policy asks for
  AUTOMATIC capture, the reading carries `ocr_engine = "demo-script (generated image, not a camera photo)"`, so
  the record says how it was made. Opening reports start at each machine's current simulated engine hours.

Timing: everything is in the past, in the tenant's time zone, on its operating weekdays, between 07:30 and 17:30
(narrowed by its operating window), and never before the seed ran. With a seed four or more days old the history
covers the last four working days plus today's work so far; with a younger seed it is compressed into the working
time since the seed (all of it today if the seed ran this morning). `--dry-run` prints the plan without signing in.

What to expect from the simulated trackers: the readings carry the phone GPS at the machine's spot on its site, so
where a tracker fix exists within 5 minutes they compare within tolerance. The simulated trackers only report while
`seed`/`feed` run, so the tracker's engine hours usually barely move between two readings: the server then adds a
TELEMETRY_MISMATCH finding to the report's reading (evidence for the approver; it does not hold the reading). That is
the control working on simulated data; show it during the demo when approving a report.

Safety: `field` signs in only as `supervisor.wambura@demo.asseta.co.tz`, with the password from
`demo-wambura-credentials.json` (never printed), and only if that e-mail, its Keycloak user id and its app user id
are the ones `seed` recorded in the state file. It uses its own throwaway Keycloak client (deleted at the end). The
float is the only office action (a supervisor cannot issue cash to themselves): it is issued under the same
temporary mandate mechanism as `seed`. `field` refuses when any field activity exists (any reading, machine report,
fuel, expense, collection or handover of the supervisor). The operations are kept in the state
file before they are sent, so after a failure `field` again re-sends the same operations, which the server answers
as duplicates.

**Billing.** Telemetry is only accepted for enrolled machines, so all 7 machines are **enrolled from today on the
tenant's subscription**. They count as billable assets on the client's next platform invoice (the seed prints
the rate and any pro-rata charge the API reports). Adjust the invoice yourself, or `retire` them (below) before
the period closes.

**Credentials.** The demo passwords are written only to `.deploy/demo-wambura-credentials.json` (mode 600, owned
by you; `.deploy/` is not in git or in backups). They are never printed. `.deploy/demo-wambura-state.json` holds
the created ids and the simulator state the feed continues from (no secrets).

**The feed.** Working machines (EX-01, EX-02, WL-01, TP-01) run on their site with the ignition on in runs of about
22 minutes, with short engine-off breaks. They only travel at
"moving" speed inside the tenant's operating window. Parked machines (GR-01, RL-01) report a fixed position with
the ignition off and never switch it on. Engine hours rise only while an engine runs. Fixes go every 30 s. Time
only moves forward: a lock file allows one feed per tenant, and each fix is later than the last one sent (kept in
the state file), so feeds never overlap and cause no "Implausible GPS jump" alerts. The seed's history is sent
paced (about 75 s) for the same reason. Once a feed stops, the trackers age as real ones would (default tracking
policy): RECENT after 5 min, STALE after 30 min (a "tracker stale" alert, resolved automatically when the feed runs
again), OFFLINE after 6 h. Run the feed during the demo, not hours before. A feed that was killed hard closes the
open engine runs when the next one starts.

**Traccar.** Production Traccar refuses unregistered devices (DEC-017). With `TRACCAR_ADMIN_EMAIL=you@...` set (the
password is asked for), `seed` registers the six simulated devices in Traccar and they report through it like
real OsmAnd devices. Without it, the fixes go straight to the gateway endpoint (`/api/v1/telemetry/traccar`) with
the gateway key from `.env.production`: the same ingestion path Traccar forwards to.

**Removing it later.** Nothing is ever deleted (audit and history stay). `scripts/seed-demo-tenant.sh retire --yes`
soft-removes what `seed` created, using the ids in the state file: it rejects machine reports still waiting for a
decision (a waiting report blocks retiring its machine), unassigns and
retires the trackers, ends the enrollments (billing stops from today), deactivates the machines, geofences, sites,
customers and staff, revokes the demo users' roles and disables their logins (and removes the Traccar
devices if `TRACCAR_ADMIN_EMAIL` is set). A step the API refuses is reported; run it again later. Report history,
positions and audit events remain, as for any retired machine.

**Going live without demo data.** When the demo tenant becomes the real company, erase its demo data instead (keeps
the tenant, subscription, accounts, staff and platform audit): backup, dry run, real run with
`scripts/reset-tenant-data.sh`, see [operating-runbook.md §11](operating-runbook.md#11-reset-a-tenants-data-before-go-live).
`seed` refuses a tenant once it was reset.

**Local rehearsal** against the dev stack (`compose.yaml`, Keycloak without `/auth`):
```bash
ENV_FILE=$PWD/.env COMPOSE_FILE=$PWD/compose.yaml STATE_FILE=/nonexistent DEMO_DIR=/tmp/demo \
  DEMO_KEYCLOAK_URL=http://keycloak:8080 DEMO_WEB_URL=http://localhost:5173 scripts/seed-demo-tenant.sh seed
```
