package com.keypod

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    @Test fun onlyDatabaseAndSettingsComeBack() {
        assertTrue(Backup.allowed("databases/ctify.db"))
        assertTrue(Backup.allowed("databases/ctify.db-wal"))
        assertTrue(Backup.allowed("shared_prefs/keypod.xml"))
        assertFalse(Backup.allowed("shared_prefs/../../lib/x.so"))
        assertFalse(Backup.allowed("/data/data/x"))
        assertFalse(Backup.allowed("files/evil.dex"))
        assertFalse(Backup.allowed("databases/other.db"))
    }
}
