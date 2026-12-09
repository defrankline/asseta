# App Store release (iOS): Mzalendo Inv. Owner and Mzalendo Inv. Supervisor

First submission of both iOS apps. Apple team `QUR5LU2383`; bundle ids `com.asseta.owner` and `com.asseta.supervisor`
(internal ids, never shown to users). Version 0.2.3 (5). Archives: `~/Documents/Asseta-apps/appstore/`.

Character counts measured with Python `len()`. App Store Connect has no Swahili localisation, so the listing is English
only (the apps are English).

## 1. One-time setup

1. **Xcode → Settings → Accounts → +** and sign in with the Apple ID of team QUR5LU2383. With that,
   `xcodebuild -exportArchive -allowProvisioningUpdates` can create the App Store profiles and upload (it fails with
   "No Accounts" without it).
2. **developer.apple.com → Certificates, IDs & Profiles → Identifiers → +** → App IDs → App, Explicit:
   `com.asseta.owner` (description "Mzalendo Inv Owner") and `com.asseta.supervisor` ("Mzalendo Inv Supervisor"). No
   capabilities (push is off in this release).
3. **App Store Connect → Apps → + → New App**, once per app:

| Field | Owner | Supervisor |
|---|---|---|
| Platforms | iOS | iOS |
| Name | `Mzalendo Inv. Owner` | `Mzalendo Inv. Supervisor` |
| Primary language | English (U.S.) | English (U.S.) |
| Bundle ID | `com.asseta.owner` | `com.asseta.supervisor` |
| SKU | `mzalendo-owner` | `mzalendo-supervisor` |
| User access | Full access | Full access |

## 2. Upload the builds

```sh
cd mobile/ios
for APP in Owner Supervisor; do
  xcodebuild -exportArchive \
    -archivePath ~/Documents/Asseta-apps/appstore/MzalendoInv-$APP-0.2.3-5.xcarchive \
    -exportPath ~/Documents/Asseta-apps/appstore/$APP-0.2.3-5 \
    -exportOptionsPlist <plist with method app-store-connect, destination upload, teamID QUR5LU2383> \
    -allowProvisioningUpdates
done
```

Or, without the command line: double-click each `.xcarchive` (opens Xcode Organizer) → **Distribute App → App Store
Connect → Upload**. The build appears in App Store Connect after processing (10–30 min). `ITSAppUsesNonExemptEncryption`
is `NO` in Info.plist, so no export-compliance question is asked.

## 3. App information (per app)

| Field | Value |
|---|---|
| Category | Primary **Business**, secondary **Productivity** |
| Content rights | Yes, contains third-party content (map tiles) and has the rights |
| Age rating | Answer **None / No** to every question → 4+ |
| Price | Free; available in Tanzania only (as on Play) |
| Support URL | https://mzalendoinvestment.com |
| Marketing URL | https://mzalendoinvestment.com |
| Privacy policy URL | https://mzalendoinvestment.com/privacy |
| Copyright | `2026 Crysalion Tech Company Ltd` |

## 4. Version page text

### Mzalendo Inv. Owner

**Subtitle** (25/30): `Approvals, cash and fleet`

**Promotional text** (115/170):

```
Approve machine reports, credit sales and expenses, and see cash with supervisors and your fleet, wherever you are.
```

**Keywords** (95/100):

```
equipment hire,machine hours,fleet,approvals,cash,rental,construction,plant hire,owner,mzalendo
```

**Description**: the English full description from `docs/play-store/listing-owner.md`, unchanged.

### Mzalendo Inv. Supervisor

**Subtitle** (28/30): `Machine hours, cash, offline`

**Promotional text** (117/170):

```
Sell machine hours, report every hour from the meter photo, and keep cash and expenses in order, even without signal.
```

**Keywords** (100/100):

```
equipment hire,machine hours,meter,field,supervisor,cash,expenses,offline,rental,plant hire,mzalendo
```

**Description**: the English full description from `docs/play-store/listing-supervisor.md`, unchanged.

### What's New (both, first version)

Not shown for a first version.

## 5. App Privacy (App Store Connect → App Privacy)

Tracking: **No** (no data used to track; no third-party SDKs; no advertising identifier). For every type below:
**Linked to the user: Yes**, **Used for tracking: No**, purpose **App Functionality** (add **Other Purposes** only if
asked for fraud/security; Apple has no such purpose, so App Functionality is enough).

| Data type | Owner | Supervisor |
|---|---|---|
| Contact Info → Name | Yes | Yes |
| Contact Info → Email Address | Yes | Yes |
| Contact Info → Phone Number | Yes (customer phones) | Yes (customer phones) |
| Financial Info → Other Financial Info | Yes | Yes |
| Location → Precise Location | No | Yes |
| Location → Coarse Location | No | Yes |
| User Content → Photos or Videos | No | Yes (meter, receipt and slip photos) |
| User Content → Other User Content | Yes | Yes |
| Identifiers → User ID | Yes | Yes |
| Identifiers → Device ID | No | Yes (random per-install id for offline sync) |
| Diagnostics, Usage Data, everything else | No | No |

iOS reads the meter with Apple Vision on the phone (no Google ML Kit), so there is no Diagnostics entry, unlike Play.

## 6. App Review information

- **Sign-in required**: Yes. Owner uses the demo accountant login, Supervisor the demo supervisor login; enter the password in the form (never in this
  repository), the same accounts as Play (`docs/play-store/app-access.md`).
- **Notes**: the "Any other information" text for each app in `docs/play-store/app-access.md`.
- **Contact**: Frank Kachinga, frank.kachinga@gmail.com, phone as you prefer.

## 7. Screenshots (required)

The apps run on iPhone and iPad, so both sets are required (up to 10 each; at least 1, aim for 5–8):

| Device | Simulator | Size |
|---|---|---|
| iPhone (Dynamic Island, medium display) | iPhone 17 Pro Max, scaled | 1206 × 2622 (App Store Connect refused 1320 × 2868 in that slot) |
| iPad 13" | iPad Pro 13-inch (M5) | 2064 × 2752 |

Capture with `xcrun simctl io booted screenshot <file>.png` while signed in as the demo user; save to
`docs/app-store/screenshots/<app>/{iphone,ipad}/01-…png`. Never save or submit anything while capturing.

## 8. Submit

Version page → **Build: +** pick 0.2.3 (5) → **Add for Review → Submit**. Choose **Manually release this version**
if you want to press Release yourself after approval (like Managed publishing on Play).
