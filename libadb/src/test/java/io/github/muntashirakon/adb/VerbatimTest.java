package io.github.muntashirakon.adb;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;

/**
 * JemRec's (1.14): the vendored libadb is the 3.1.1 tag's, byte for byte, but
 * for the files PATCHES.md lists - so a change to upstream's code cannot go in
 * without being listed and marked, and a rebase onto a new tag starts from a
 * diff that is only the patches. UPSTREAM.sha256 is the tag's: its src/ and
 * its licence texts (COPYING, LICENSES/). build.gradle.kts makes both inputs
 * of the test task, so an edit to either runs this again.
 */
public class VerbatimTest {

    /** The files PATCHES.md lists, each change in them marked PATCHED. */
    private static final Set<String> PATCHED = new HashSet<>(Arrays.asList(
            "src/main/java/io/github/muntashirakon/adb/AdbConnection.java",
            "src/main/java/io/github/muntashirakon/adb/AdbStream.java"));

    /** JemRec's own files in the tree, not upstream's. */
    private static final Set<String> OURS = new HashSet<>(Arrays.asList(
            "src/test/java/io/github/muntashirakon/adb/VerbatimTest.java",
            "src/test/java/io/github/muntashirakon/adb/OpenTest.java"));

    @Test
    public void everyFileIsTheTagsButThePatchedOnes() throws Exception {
        Set<String> differing = new TreeSet<>();
        Set<String> listed = new HashSet<>();
        for (String line : Files.readAllLines(new File("UPSTREAM.sha256").toPath(), StandardCharsets.UTF_8)) {
            if (line.startsWith("#") || line.isEmpty()) continue;
            String hash = line.substring(0, 64);
            String path = line.substring(66);
            listed.add(path);
            if (!hash.equals(sha256(new File(path).toPath()))) differing.add(path);
        }
        assertEquals("files that differ from the tag", new TreeSet<>(PATCHED), differing);

        Set<String> unlisted = new TreeSet<>();
        for (String folder : new String[]{"src", "LICENSES"}) {
            try (Stream<Path> files = Files.walk(new File(folder).toPath())) {
                files.filter(Files::isRegularFile)
                        .map(p -> p.toString().replace(File.separatorChar, '/'))
                        .filter(p -> !listed.contains(p) && !OURS.contains(p))
                        .forEach(unlisted::add);
            }
        }
        assertEquals("files neither the tag's nor JemRec's own", new TreeSet<String>(), unlisted);
    }

    /** Each patched file says where it was changed. */
    @Test
    public void eachPatchedFileIsMarked() throws IOException {
        List<String> unmarked = new ArrayList<>();
        for (String path : PATCHED) {
            String text = new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
            if (!text.contains("PATCHED (JemRec")) unmarked.add(path);
        }
        assertEquals(new ArrayList<String>(), unmarked);
    }

    private static String sha256(Path file) throws IOException, NoSuchAlgorithmException {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(String.format("%02x", b));
        return hex.toString();
    }
}
