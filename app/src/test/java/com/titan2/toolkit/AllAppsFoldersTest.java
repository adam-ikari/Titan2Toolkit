package com.titan2.toolkit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

/** 抽屉文件夹配置的 JSON 往返与默认值行为。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class AllAppsFoldersTest {

    @Test
    public void emptyConfigGivesNoFolders() {
        assertTrue(AllAppsFolders.parse("[]").isEmpty());
        assertTrue(AllAppsFolders.parse(null).isEmpty());
        assertTrue(AllAppsFolders.parse("broken json").isEmpty());
    }

    @Test
    public void jsonRoundTripKeepsOrderAndPackages() {
        List<AllAppsFolders.Folder> folders = Arrays.asList(
                new AllAppsFolders.Folder("f1", "工具", Arrays.asList("com.a", "com.b")),
                new AllAppsFolders.Folder("f2", "工作", Arrays.asList("com.c")));

        List<AllAppsFolders.Folder> parsed = AllAppsFolders.parse(AllAppsFolders.toJson(folders));

        assertEquals(2, parsed.size());
        assertEquals("f1", parsed.get(0).id);
        assertEquals("工具", parsed.get(0).name);
        assertEquals(Arrays.asList("com.a", "com.b"), parsed.get(0).packages);
        assertEquals("f2", parsed.get(1).id);
    }

    @Test
    public void folderIntentCarriesId() {
        Intent intent = AllAppsFolders.folderIntent("f1");
        assertEquals("f1", AllAppsFolders.folderIdFromIntent(intent));
        assertTrue(AllAppsFolders.isFolderComponent(intent.getComponent()));
    }
}
