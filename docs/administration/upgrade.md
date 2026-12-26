# Upgrade and rollback

**Paper or Velocity · target Sentinel 2.2 (expected).** Have maintenance access to
all nodes and storage, a staging instance and the current jars. Result: a verified
upgrade or a return to the last consistent snapshot.

1. Identify the installed version in the startup log. Read the intervening
   [changes](../../CHANGELOG.md), [target release notes](https://github.com/MrRoxandi/Sentinel/releases)
   and [compatibility table](../getting-started/compatibility.md). Confirm the upgrade
   path before proceeding. Keep database engine changes separate.
2. Block joins and stop every writer. Back up the database, plugin data directory
   (including `secret.key`), jars and add-ons together. Verify restoration on isolated
   storage before using the new jar. Keep staging off production bots and databases.
3. Replace the [platform jar](../getting-started/installation.md) and update compatible
   add-ons. Preserve the live config. Start one instance and check migration logs and
   `sentinel doctor`. Start the remaining nodes on the same version and check each.
4. [Test staff and regular logins](../getting-started/staff-rollout.md#check-enforcement)
   with existing test accounts before reopening. Keep the bypass drill on staging.

**If migration or verification fails:** keep joins closed. Stop all nodes and retain
the failed state for diagnosis. Restoring a snapshot discards later changes. Restore
the matching database, data directory and old jars together; never start an old jar
against an upgraded schema. Repeat the checks appropriate to the restored version.

Next: [diagnose startup or login failures](troubleshooting.md).
