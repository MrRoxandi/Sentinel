# Primary login before Sentinel

**Expected integrations:** Sentinel 2.2 on Paper 1.21.11 with AuthMe Reloaded 5.6+
(API v3), or Velocity 3.4.0 with LimboAPI 1.1.27 and LimboAuth 1.1.x, JDK 21.
**Requires:** isolated staging, console, known test identity and working primary
login. **Result:** primary login succeeds first, then staff must confirm Telegram.

1. Keep online mode for normal online deployments. Where a password plugin is
   required, configure it first and verify a failed or abandoned login prevents play.
   Record the UUID; changing identity/forwarding modes can strand links.
2. Install both plugins on the same side and restart. Detection is automatic;
   verify the startup log and `sentinel doctor`:

   | Recipe | Startup evidence to look for | Required behavior |
   | --- | --- | --- |
   | [Paper](paper.md) | `Using AuthMe API`, doctor `Primary authentication: authme.` | AuthMe controls `/login`; Sentinel waits up to five minutes for authentication, then uses the in-world gate. Configure AuthMe to disconnect earlier on timeout. |
   | [Velocity](velocity.md) | `Using LimboAuth API` with class name, doctor `Primary authentication: limboa.` | LimboAuth owns unauthenticated connections. It must block backend entry and trigger a new pre-connect after login. |

3. Complete enrollment after primary login. Revoke the test session and clear the
   primary plugin's remembered login. Retry with a bad password: no gameplay or
   second-factor card. Retry with a correct password: deny the card and verify no
   gameplay. Retry and approve: expect entry with the original UUID.
4. Repeat with RegularTest and the recipe's normal link policy. Stop rollout on
   missing detection, premature access or a second freeze. Restore the known-good
   plugin combination; [reflection-based bridges](../features/auth-integrations.md)
   can stop detecting a changed API. Sentinel alone cannot authenticate a name.
