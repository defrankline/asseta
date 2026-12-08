"""The platform's name as users see it (e-mails, SMS, notifications, PDF printouts, API title).

The platform was renamed from Asseta to Mzalendo Investment in December 2026. Internal identifiers (the `asseta`
package, ASSETA_* settings, database, Keycloak realm, app IDs) keep the old name on purpose: users never see them.
"""

BRAND_NAME = "Mzalendo Investment"
BRAND_PLATFORM = f"{BRAND_NAME} platform"  # the platform's own console, as opposed to a client company
