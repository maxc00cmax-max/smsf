# Licence checks, duplicate prevention and data retention

How the phone decides whether it may keep forwarding, what it does when a carrier callback
goes missing, and how long it keeps what it forwarded.

## Licence heartbeat

The signed offline token is still the trust anchor: it carries the expiry the admin signed and
the app verifies it with a public key compiled into the build. The heartbeat adds the one thing
an offline token cannot do on its own: notice a revocation that happened after activation.

Where it runs: the 24/7 foreground service (`SmsForwardService`), in the same loop that drains
the queue. There is no WorkManager job and no alarm, so a phone that stops the service stops
checking, which is the same condition under which it stops forwarding.

| Rule | Value | Why |
| --- | --- | --- |
| Interval | 6 hours | Fast enough that a revoked shop stops the same day |
| Jitter | ±45 minutes, derived from the last successful check | A fleet activated together must not call the server in the same minute forever |
| Grace | 72 hours after the last successful check | A shop with a weekend-long outage keeps forwarding |
| Endpoint | `POST /v1/license/status` with `{token, deviceId}` | Already served by the backend; returns `active`, `revoked`, `expired` or `locked` |

The verdict (`LicenseHeartbeatPolicy.decide`) blocks forwarding only in three cases:

- the server says `revoked` or `locked` (an unknown token counts as revoked);
- the server says `expired`;
- the backend is configured, a check succeeded at some point, and nothing has succeeded for
  more than 72 hours.

A phone with no backend URL configured keeps working off the token's own expiry. That is
deliberate: an offline installation has nobody to ask, and blocking it would punish a paying
shop for a configuration the app cannot complete.

What the shop sees: the dashboard shows the verdict whenever it is not a plain confirmation, and
the foreground notification says the same sentence. Revoked and expired mark the queued rows
failed with that reason, so they appear in the log; an unreachable backend leaves the rows
queued, because connectivity is not the message's fault.

## Duplicate prevention

Two rules, one on each side of the send:

1. **The carrier's sent callback is final.** A row goes `PENDING → SENDING → SENT` (or
   `DELIVERED`), and a row in `SENT` or `DELIVERED` is never picked up for sending again.
2. **A missing callback never turns into a resend.** If a row stays `SENDING` for more than five
   minutes, the service marks it `SENT_UNCONFIRMED` with the reason "لم يصل تأكيد الشبكة". That
   state is terminal: it is visible in the log, it is not retried, and it never re-enters the
   queue. Resending a message that may already have reached the customer is worse than leaving
   it visibly unconfirmed.

Every forwarded message also carries a short reference, `#<queue row> · dd/MM HH:mm`, taken from
the original arrival time. If the network or the carrier does deliver twice, the receiver sees
the same reference twice instead of assuming the shop charged twice.

## Retention window

Stored message bodies are kept for 7 days by default (`ForwardingConfig.bodyRetentionDays`,
clamped to 1..90). Once an hour the service replaces older bodies with
`[حُذف النص بعد انتهاء مدة الاحتفاظ]` and keeps the rest of the row: sender, section, channel,
status, error reason and timestamps. The log still answers "did this message go out", and OTPs
and amounts stop living on the phone.

## Signature pinning

`TamperIntegrityMonitor` no longer trusts the first certificate it sees. The old behaviour stored
that hash in the app's own vault, which protects nobody (whoever can re-sign the APK can write
the value too) and would have locked out every installed phone the day the app was signed with a
new key.

Now the accepted certificate hashes are compiled into the build (`ApkSignaturePins`), debug
builds are unpinned, and an unreadable signature is never treated as tampering. Rotating the
signing key is a two-step release: ship a build that trusts both the old and the new certificate,
then a later build that trusts only the new one.

## Telegram channel operations

- The shop can re-test the channel at any time from the Telegram card ("اختبار القناة الآن").
  The test goes through the real queue with the real credentials, so the result in the log is the
  same one a forwarded message would get.
- The admin can attach or replace the bot on an existing licence from the server licence list,
  instead of issuing a new licence. The action calls the same signed admin endpoint with the
  licence hash.
- A shop that only uses Telegram is never shown a phone number: the dashboard summary and the
  service notification name the Telegram chat instead, and the SMS balance test only appears when
  SMS is one of the selected channels.
