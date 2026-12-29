package ru.mailcloud.web;

import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DaySyncPlannerTest {
    private static final String ROOT = "https://webdav.cloud.mail.ru/";

    @Test
    public void prioritizesVisiblePageUrlsAndKeepsTheRemainingDayEntries() {
        ArrayList<String> ordered = DaySyncPlanner.prioritizeVisibleUrls(
                Arrays.asList(ROOT + "B.jpg", ROOT + "A.jpg", ROOT + "B.jpg"),
                Arrays.asList(ROOT + "A.jpg", ROOT + "B.jpg", ROOT + "C.jpg"));

        assertEquals(Arrays.asList(
                ROOT + "B.jpg", ROOT + "A.jpg", ROOT + "C.jpg"), ordered);
    }

    @Test
    public void groupsSeveralDayFilesByTheirParentFolder() throws Exception {
        LinkedHashMap<String, ArrayList<String>> groups =
                DaySyncPlanner.groupUrlsByParent(Arrays.asList(
                        ROOT + "Camera/IMG_1.jpg",
                        ROOT + "Camera/VID_2.mp4",
                        ROOT + "Archive/2025/IMG_3.jpg"), ROOT);

        assertEquals(2, groups.size());
        assertEquals(2, groups.get(ROOT + "Camera/").size());
        assertEquals(1, groups.get(ROOT + "Archive/2025/").size());
    }

    @Test
    public void treatsTheWebDavRootAsAValidParentFolder() throws Exception {
        assertEquals(ROOT, DaySyncPlanner.parentFolderUrl(ROOT + "IMG_1.jpg", ROOT));
    }

    @Test
    public void rejectsUrlsOutsideTheConfiguredWebDavRoot() {
        try {
            DaySyncPlanner.parentFolderUrl("https://example.com/IMG_1.jpg", ROOT);
            throw new AssertionError("Expected IOException for an external URL");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("вне корня"));
        }
    }

    @Test
    public void findsOnlyCachedEntriesMissingFromTheRemoteListing() {
        ArrayList<String> missing = DaySyncPlanner.findMissingUrls(
                Arrays.asList(ROOT + "A.jpg", ROOT + "B.jpg", ROOT + "C.jpg"),
                new HashSet<>(Arrays.asList(ROOT + "A.jpg", ROOT + "C.jpg")));
        assertEquals(1, missing.size());
        assertEquals(ROOT + "B.jpg", missing.get(0));
    }

    @Test
    public void comparesUrlsWithoutTrailingSlashDifferences() {
        ArrayList<String> missing = DaySyncPlanner.findMissingUrls(
                Arrays.asList(ROOT + "folder/"), new HashSet<>(Arrays.asList(ROOT + "folder")));
        assertTrue(missing.isEmpty());
    }
}
