# Reply to App Review: Guideline 2.1, Information Needed (December 2026)

Apple rejected both apps, version 0.2.3 (5), with the same message: "Guideline 2.1 - Information Needed - New App Submission".
It is not a bug report. Apple wants a screen recording from a real iPhone and answers to six questions.

For each app:

1. Record the screen on an iPhone (steps below).
2. In **App Review**, open the rejected submission, choose **Reply to App Review**, paste the text below and attach the recording.
3. Paste the same text into **App Review Information → Notes** on the version page.
4. Press **Resubmit to App Review**.

## Screen recording (one per app, on an iPhone with the latest iOS)

Turn on recording: **Control Center → Screen Recording**. Install the app from TestFlight. Apple wants the recording to start with launching the app.

- **Owner:** tap the app icon → **Sign in** → company sign-in page → sign in with the demo owner login. Then show Overview, Approvals (open one item without deciding it), Fleet (map), and More → cash, field spend and notifications. Then show **My account → Delete my account** up to the confirmation step, and cancel there. Last, sign out.
- **Supervisor:** tap the app icon → **Sign in** → sign in with the demo supervisor login. Then show Home, **Sell hours** (open the form), **Machine report** with a meter photo (the camera permission prompt is fine), Money and Dashboard. Then show **My account → Delete my account** up to the confirmation step, and cancel there. Last, sign out.

Keep each recording to about 2–3 minutes. Don't show the password as you type it: iOS hides it in the password field.

## Text to paste (Owner)

```
1. Screen recording: attached. It was recorded on an iPhone with the latest iOS and starts with launching the app. It shows sign-in, the main screens, where an account is deleted (My account > Delete my account, cancelled before confirming so that the demo account stays available) and sign-out. The app has no in-app account registration: the company creates accounts for its staff.

2. Purpose and audience: Mzalendo Inv. Owner is for owners and managers of equipment-hire (plant-hire) companies in Tanzania, such as excavators and trucks hired out by the hour. Machines work far from the office, and field supervisors collect cash and record hours, so owners lose revenue they cannot see. The app shows the owner every machine's reported hours, cash held by each supervisor, and expenses. The owner approves or rejects machine reports, credit sales and expenses from the phone. The value is accountability: every hour and every shilling is recorded and approved by someone other than the person who proposed it.

3. Access: tap "Sign in". The company sign-in page (mzalendoinvestment.com) opens. Use the demo login in the App Review Information section. If asked to choose a company, choose the demo company. Overview shows the summary, Approvals lists requests waiting for a decision, Fleet shows the machine map, and More holds cash, field spend, notifications and settings. No sample files are needed.

4. External services: our own server (hosted on DigitalOcean) runs the app's backend and its sign-in service (Keycloak, self-hosted). Brevo sends e-mail (password reset and notifications). Apple MapKit shows the fleet map. The app has no third-party SDKs, analytics, advertising, AI services or payment processors.

5. Regions: the app is offered in Tanzania only. It works the same everywhere.

6. Regulated industry: not applicable. The app records a company's own business operations. It does not move money, take payments, lend or give financial advice, and it contains no protected third-party material.

7. In-App Purchase: none. The app is free. Companies arrange use of the service directly with us, outside the app, and nothing is sold or unlocked in the app.
```

## Text to paste (Supervisor)

```
1. Screen recording: attached. It was recorded on an iPhone with the latest iOS and starts with launching the app. It shows sign-in, selling machine hours, a machine report from a meter photo, the money screens, where an account is deleted (My account > Delete my account, cancelled before confirming so that the demo account stays available) and sign-out. The app has no in-app account registration: the company creates accounts for its staff.

2. Purpose and audience: Mzalendo Inv. Supervisor is for field supervisors of equipment-hire (plant-hire) companies in Tanzania. Supervisors hire out machines such as excavators and trucks by the hour, often where there is no mobile signal. In the app they sell machine hours to customers, report each machine's hours from a photo of its hour meter (read on the phone with Apple Vision), and record cash received and expenses with receipt photos. Their work saves offline and syncs when the phone has signal. The value is accurate, provable records: the company sees the same numbers the supervisor captured in the field, and its managers approve them.

3. Access: tap "Sign in". The company sign-in page (mzalendoinvestment.com) opens. Use the demo login in the App Review Information section. If asked to choose a company, choose the demo company. Home shows the main actions: Sell hours, Machine report, Money and Dashboard, and the side menu has the rest. The app asks for the camera only when you photograph a meter or receipt. It asks for location only for a meter reading, and you can decline and continue. No sample files are needed.

4. External services: our own server (hosted on DigitalOcean) runs the app's backend and its sign-in service (Keycloak, self-hosted). Brevo sends e-mail (password reset and notifications). Apple Vision reads the meter on the device. The app has no third-party SDKs, analytics, advertising, AI services or payment processors.

5. Regions: the app is offered in Tanzania only. It works the same everywhere.

6. Regulated industry: not applicable. The app records a company's own business operations. It does not move money, take payments, lend or give financial advice, and it contains no protected third-party material.

7. In-App Purchase: none. The app is free. Companies arrange use of the service directly with us, outside the app, and nothing is sold or unlocked in the app.
```

## If Apple answers with Guideline 3.2 (business-only app)

Apple may say the apps are only for one company's staff and should not be on the public App Store. In that case the answer is **Unlisted App Distribution**: the app stays on the App Store, but only people with the link can find it. Request it at developer.apple.com/contact/request/unlisted-app with the App Store Connect app ids 6844646768 and 6844646991.
