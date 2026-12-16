# TripLedger Privacy Policy

> **Draft for the owner to complete and have reviewed by a lawyer before publication.** Items in [brackets] must be
> filled in. Written to match what the app actually does as of Phase 10 (2026-12-16) and India's Digital Personal
> Data Protection Act, 2023 (DPDP Act). If the app changes what it collects, update this policy first.

**Effective date:** [date] · **Data Fiduciary:** [legal entity name, address] · **Contact / Grievance Officer:**
[name, email, postal address]

TripLedger helps groups of friends record shared trip expenses, run a common fund, chat and settle up. This policy
explains what personal data we process, why, who else receives it, how long we keep it and what rights you have.

## 1. What we collect

| Data | From | Why (purpose) |
|---|---|---|
| **Account**: name, email, password (stored only as an Argon2id hash), optional phone number | You, at sign-up and in Profile | To create and secure your account and let friends recognise you |
| **UPI ID** (optional), on your profile or per group | You | So friends can pay you back from their own UPI app |
| **Group data**: group name and dates, members' names and nicknames, roles | You and other members | To run the group. Members can add people who do not use the app yet, by name only |
| **Money records**: expenses, who paid and who shares them, fund contributions, settlement plans, payments you mark as made or received, notes and references you type | You and other members | Shared accounting for the group: balances, settlement, exports |
| **Receipts**: photos or PDFs you attach (the app removes location and other metadata from photos before uploading) | You | Proof for an expense |
| **Chat messages** in a group | You and other members | Group conversation; if the assistant is on, to suggest expenses (see §3) |
| **Device data**: a push notification token, device platform | Your phone, if you allow notifications | To send notifications |
| **Technical data**: IP address, request time and identifiers, app version | Your phone's connection | Security (rate limits against password guessing), troubleshooting |

We **never** ask for or store UPI PINs, OTPs, card numbers, net-banking credentials or bank statements, and we do not
access your Google Pay, PhonePe, Paytm or bank transaction history. When you pay through UPI, your own UPI app handles
the payment; TripLedger only records what you and the receiver confirm.

## 2. Legal basis

We process personal data with your **consent** (given when you create an account, and for optional features such as
notifications and the chat assistant), and for **legitimate uses** permitted by the DPDP Act, such as complying with
law. You can withdraw consent at any time (see §6); withdrawal does not affect processing done before it.

When you add someone who does not use the app (by name), you confirm that they know their name and share of costs
are being recorded for the group.

## 3. The chat assistant (AI)

If the group's assistant is on, messages posted in the group chat are sent to **Anthropic** (the provider of the
Claude AI model) so it can suggest expenses, together with the group's member names and nicknames. Suggestions are
only proposals: a person must confirm them, and the AI can never change balances or records by itself. Anthropic
processes this data on our behalf under its commercial terms and does not use it to train its models [confirm
against the current Anthropic commercial terms and data retention settings for the account]. Contact details (email,
phone, UPI ID) are not sent.

## 4. Who receives your data

- **Other members of your groups** see your name, your UPI ID for that group (if you set one), and the expenses,
  payments, messages and receipts in the groups you share. Group admins can download an Excel export of the group's
  records.
- **Service providers (Data Processors)** that run the service for us, under contracts that bind them to our
  instructions:
  - MongoDB Atlas (database hosting) — [region, e.g. Mumbai, India]
  - [Object storage provider] (receipts and exports) — [region]
  - [Hosting provider] (application servers) — [region]
  - Anthropic (chat assistant, if on) — United States
  - Expo (push notification delivery) — United States
- **Authorities**, when required by law.

We do not sell personal data and do not use it for advertising.

**Transfers outside India:** some providers above process data outside India. We transfer data only to countries not
restricted by the Government of India under the DPDP Act.

## 5. How long we keep it

| Data | Kept |
|---|---|
| Account data | Until you delete your account |
| Group records (expenses, fund, payments, settlement, chat, receipts) | While the group exists. A deleted group is hidden from everyone and its records are kept for [period] for disputes and legal obligations, then erased |
| Financial audit trail | [period, e.g. 8 years, per applicable accounting/tax rules if any apply; otherwise as long as the group's records] |
| Sign-in sessions | Up to 30 days of inactivity |
| Notifications | [period] |
| Excel exports | 7 days |
| Server and proxy logs (include IP addresses) | Up to [30] days |
| Backups | Up to 35 days (monthly snapshots up to 12 months), then overwritten |

## 6. Your rights

You can:

- **Access and correct** your data: Profile shows and edits your name, phone and UPI ID. For a copy of everything we
  hold about you, email [contact].
- **Delete your account**: Profile → Delete account. This erases your name, email, phone and UPI IDs, push tokens
  and notifications, and signs you out on every device. **Records of shared expenses and payments stay in your
  groups under the name you had**, because other members' balances depend on them and financial records cannot be
  silently removed. If you are the only admin of a group, or hold a group's common fund during a trip, you must first
  hand that over. To have your name in those records replaced as well, email [contact].
- **Withdraw consent** for notifications (phone settings) or the assistant (ask the group admin to turn it off).
- **Nominate** a person to exercise your rights in case of death or incapacity, by emailing [contact].
- **Complain**: contact our Grievance Officer [name, email]; we respond within [7] days and resolve within [30].
  If you are not satisfied, you may complain to the Data Protection Board of India.

## 7. Security

Data is encrypted in transit (HTTPS/TLS) and at rest. Passwords are hashed with Argon2id; sign-in tokens are kept in
your phone's secure keystore. Access to production data is limited to authorised staff, logged, and protected with
multi-factor authentication. Financial records are append-only and checked automatically every night. The app keeps a
copy of your groups on your phone so it works offline; it is erased when you sign out.

If a personal data breach occurs, we will inform the Data Protection Board of India and affected users as the DPDP
Act requires.

## 8. Children

TripLedger is not intended for anyone under 18. We do not knowingly process children's data; if you believe a child
has an account, contact us and we will delete it.

## 9. Changes

We will notify you in the app before material changes take effect.

## 10. Contact

[Data Fiduciary name] · [email] · [address] · Grievance Officer: [name, email]
