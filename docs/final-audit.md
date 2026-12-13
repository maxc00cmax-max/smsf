# The final audit: her rules, where each one is enforced, and the test that proves it

Round ten. Every line below was checked against the code in this repository and against a named
test. Where a rule has no test, the line says so instead of claiming one. Nothing here is a claim
about the no-login build: that project is not in this repository, and round one's parity work is
the only place its features were compared (see the note at the end).

## The licence and the login

| Rule | Enforced in | Proven by |
| --- | --- | --- |
| An admin token signs in, opens a session, issues a licence once, and a second activation of the same token is refused | `worker/src/` (issue, activate, revoke), `AdminSessionPolicy`, `LicenseIssuePolicy` | `AdminLoginPolicyTest`, `AdminSessionPolicyTest`, `LicenseIssuePolicyTest`, `LicenseUseStatePolicyTest`, and the live-worker proof recorded in the audit report (admin session 200, issue 200, first activate 200, second activate 409, logout 200) |
| A lapsed or revoked licence stops forwarding on a phone nobody opens | `LicenseHeartbeatPolicy`, `SmsForwardService.startRetryMonitorLoop` | `LicenseHeartbeatPolicyTest` |
| An offline token's expiry is applied, not just displayed | `OfflineExpiryPolicy`, `OfflineExpiryEnforcer` | `OfflineExpiryPolicyTest`, `OfflineExpiryEnforcerTest` |
| No send path runs without a live licence | `SmsForwardService` (loop), `ManualSendPolicy` (the three buttons) | `ManualSendPolicyTest`, and the service loop's own stop condition |
| The app's own safety writes are never blocked by the settings lock | `SecurityRepository.saveForwardingConfig` (`SaveOrigin.INTERNAL`) | `SettingsFreezeTest` "the app's own safety write still goes through when the settings are frozen" |

## The PIN

| Rule | Enforced in | Proven by |
| --- | --- | --- |
| Four wrong tries cost nothing | `PinLockoutPolicy` | `PinLockoutPolicyTest` "the first four wrong tries cost nothing but the count" |
| The fifth starts a thirty second wait, doubling to five minutes | `PinLockoutPolicy` | "the fifth wrong try starts a thirty second wait", "the wait doubles and stops at five minutes" |
| The tenth needs the admin token | `PinLockoutPolicy` | "after ten wrong tries only the admin token gets back in" |
| A wrong PIN never wipes anything | `PinLockoutPolicy` (counts and waits only) | the same file: no branch deletes; "the state survives a restart because it is plain data" |
| A forgotten PIN has a way back on the gated build | `PinRecoveryRoute` | `PinRecoveryRouteTest` |
| The lock button locks | `AppLockPolicy`, `MainViewModel.lockApp` | `AppLockPolicyTest`, and the round three screenshot |

## The money surface

| Rule | Enforced in | Proven by |
| --- | --- | --- |
| Only her two real VF-Cash formats count | `MoneyLedgerPolicy` | `MoneyLedgerPolicyTest`, `Round1MoneyMathAuditTest` |
| A total carries the message count and the period | `MoneyLedgerPolicy` reply builder | "the received reply names the count, the amount and the period" |
| The principal headline, the fee beneath | `MoneyLedgerPolicy` | "the sent reply keeps the fee and the outflow apart" |
| An unreadable message is skipped and counted, never guessed | `MoneyLedgerPolicy` | "skipped messages are named in the reply, never folded into the total" |
| Money commands only in an approved private chat; a group gets a plain refusal with no figure | `MoneyChatApproval` | `MoneyChatApprovalTest` (five cases, including "a group id cannot be approved even through the settings path") |
| A reset moves a baseline and never deletes | `MoneyLedgerDao.reset`, `MoneyBotRouter` | `MoneyLedgerDaoTest` "a reset moves the baseline, keeps the old one and leaves every row in place", `MoneyBotRouterTest` "a reset asks first and never fires on the first press" |
| A burst of payments still counts each payment once | `MoneyLedgerDao` unique key | `MoneyLedgerDaoTest` "a burst of money messages counts every movement once, and a resend adds nothing" |

## Volume, ordering and retention

| Rule | Enforced in | Proven by |
| --- | --- | --- |
| Volume grows the queue instead of dropping messages | `QueueCapPolicy` (`BACKLOG_CEILING` = 50,000) | `QueueCapPolicyTest` "a burst of six hundred and twenty loses nothing", "the queue is trimmed to the cap and the oldest go first" |
| A dropped row is still in the log with a reason, and can be put back | `QueueCapPolicy.countDropped`, `requeueDropped`, `UserNotDeliveredCard` | "a dropped row is still in the log, with a reason" |
| The drain is a batch, not the whole backlog at once | `SmsDispatcher.drainQueue` | "the drain is a batch, never the whole backlog" |
| Retention never clears an undelivered body; delivery state first, age second | `SmsDispatcher.pruneBodiesBefore`, `SmsDispatchDao.deleteTerminalBefore` | `SmsQueueReliabilityTest.onlyDeliveredRowsAgeOutWhileAnythingStillOwedStays`, `RetentionAndPinPolicyTest`, `RetentionSettingTest` |
| One message in flight per destination, clocked by send results | `SmsDispatcher` | `DispatchFanOutTest`, `DispatchPolicyTest` |

## The lock

| Rule | Enforced in | Proven by |
| --- | --- | --- |
| Once the shop is running, her own settings changes are refused | `SettingsLockStore`, `SecurityRepository.saveForwardingConfig` | `SettingsFreezeTest` |
| The destination list is locked too, and the admin session is the way through | `DestinationLockPolicy` | `DestinationLockPolicyTest` (three cases) |
| A locked phone cannot shorten the retention window, and is not told it did | `MainViewModel` retention save | `SettingsFreezeTest` "the retention window cannot be shortened from a locked phone" |
| A locked phone cannot change the channel, and the screen does not show a change it did not store | `MainViewModel.setChannelSelection` | `SettingsFreezeTest` "the channel choice cannot be changed from a locked phone" |
| Logging out or revoking from a locked phone still switches forwarding off | `MainViewModel` logout and revoke paths (`SaveOrigin.INTERNAL`) | round seven's change; the internal-write rule is proven by `SettingsFreezeTest` |

## The framework's own callbacks

| Rule | Enforced in | Proven by |
| --- | --- | --- |
| Every callback the app registers is guarded, not only the notification listener | `FrameworkCallbackGuard` applied in `SmsForwardService.onCreate`/`onStartCommand`, `NotificationRelayService.onNotificationPosted`, the listener | `FrameworkCallbackGuardTest`, `RoundFourEdgeAuditTest` |

## What this document does not claim

- **Parity with the no-login build.** That project is not in this repository. Round one added the
  features I could name from it: the direct Telegram route, the PIN gate in the shipping build, the
  forgotten-PIN way back, and the settings and destination locks. I can find no complete feature
  list for the no-login build anywhere in this repository, so I cannot assert "every feature exists"
  beyond those four. If she has that list, it belongs in this file and each line needs a test.
- **The one line that stays hers.** The accepted master-token login is proven against the live
  worker and, at the end, through the real artifact. The proof is recorded in the audit report, not
  in a test, because it needs her token.
- **The CI flake.** The unit-test job occasionally fails every Robolectric class with
  `AssertionError at MavenArtifactFetcher.java` when the android-all jar cannot be downloaded. It is
  a network failure in the runner, not a code failure; the fix is to re-run the job.
