# UCS event fixtures (WP6)

Dummy data: every person was typed on the emulator by the project owner (2026-12-02) and then
de-identified by `ucs-fixtures.ts` (names, phones, IDs, locations, facilities and the treatment
supporter replaced with fake values; birth date kept as the year only). `UCSFixtureSafetyTest`
fails if any value here looks like a real phone, a real UUID or an IP address.

One manual correction: in `referral_registration.json`, `referral_appointment_date` was taken for a
phone number by the cleaner. The app writes `now.getTime()` (epoch ms) to both `referral_date` and
`referral_appointment_date` (opensrp-client-chw `ReferralTaskFactory`), so it was restored to the
`referral_date` value. The appointment date the CHW chose is on the screening
(`referral_appointment_date`, `dd-mm-yyyy`).

The cleaner also emptied `humanReadableValues` on facility fields, so the facility-name path (D7 A)
is tested with a hand-made event in the test code, not with these files.
