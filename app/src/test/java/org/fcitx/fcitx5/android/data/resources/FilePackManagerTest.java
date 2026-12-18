// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.resources;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class FilePackManagerTest {
    private static final String SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final FilePackManager.Manifest MANIFEST = new FilePackManager.Manifest("rime", SHA,
        List.of(new FilePackManager.Artifact("pack.zip", "https://example.com/pack.zip", 3, SHA)));

    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void readingStatusFromAnotherInstancePreservesActiveDownload() throws Exception {
        File root = temporary.newFolder();
        CountDownLatch opened = new CountDownLatch(1);
        CountDownLatch continueDownload = new CountDownLatch(1);
        FilePackManager.Source source = (url, cancellation) -> {
            opened.countDown();
            try {
                if (!continueDownload.await(10, TimeUnit.SECONDS)) {
                    throw new java.io.IOException("Timed out waiting for the status read");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new java.io.IOException(interrupted);
            }
            return new ByteArrayInputStream(new byte[] {'a', 'b', 'c'});
        };
        FilePackManager writer = new FilePackManager(root, source);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var result = executor.submit(() -> writer.download(MANIFEST,
                new FilePackManager.Cancellation(), (done, total, file) -> {}));
            assertTrue("The writer reached the source while staging exists",
                opened.await(10, TimeUnit.SECONDS));
            FilePackManager reader = new FilePackManager(new File(root, "."), source);
            assertNull(reader.validatedDirectory(MANIFEST));
            assertEquals("Reading state must preserve the active staging folder", 1,
                root.listFiles((directory, name) -> name.endsWith(".partial")).length);
            continueDownload.countDown();
            assertEquals(result.get(10, TimeUnit.SECONDS), reader.validatedDirectory(MANIFEST));
        } finally {
            continueDownload.countDown();
            executor.shutdownNow();
        }
    }

    @Test public void constructingManagerStillRecoversAnAbandonedDownload() throws Exception {
        File root = temporary.newFolder();
        File abandoned = new File(root, ".rime-00000000-0000-0000-0000-000000000000.partial");
        assertTrue(abandoned.mkdir());
        new FilePackManager(root, (url, cancellation) -> null);
        assertFalse(abandoned.exists());
    }

    @Test public void retriesNextSourceWhenReadingAnOpenMirrorTimesOut() throws Exception {
        List<String> attempts = new ArrayList<>();
        String mirror = "https://mirror.example.com/pack.zip";
        FilePackManager.Source sources = new FilePackManager.Source() {
            @Override public List<String> downloadUrls(String url) { return List.of(mirror, url); }

            @Override public InputStream open(String url, FilePackManager.Cancellation cancellation) {
                attempts.add(url);
                if (!url.equals(mirror)) return new ByteArrayInputStream(new byte[] {'a', 'b', 'c'});
                return new FilterInputStream(new ByteArrayInputStream(new byte[] {'a'})) {
                    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                        int read = super.read(bytes, offset, length);
                        if (read < 0) throw new SocketTimeoutException("Mirror stopped mid-transfer");
                        return read;
                    }
                };
            }
        };
        FilePackManager manager = new FilePackManager(temporary.newFolder(), sources);
        File installed = manager.download(MANIFEST, new FilePackManager.Cancellation(), (done, total, file) -> {});
        assertEquals(List.of(mirror, MANIFEST.files.get(0).url), attempts);
        assertArrayEquals(new byte[] {'a', 'b', 'c'}, Files.readAllBytes(new File(installed, "pack.zip").toPath()));
        assertEquals(installed, manager.validatedDirectory(MANIFEST));
    }

    @Test public void cancellationDuringMirrorReadNeverStartsAnotherSource() throws Exception {
        List<String> attempts = new ArrayList<>();
        String mirror = "https://mirror.example.com/pack.zip";
        FilePackManager.Source sources = new FilePackManager.Source() {
            @Override public List<String> downloadUrls(String url) { return List.of(mirror, url); }

            @Override public InputStream open(String url, FilePackManager.Cancellation cancellation) {
                attempts.add(url);
                return new FilterInputStream(new ByteArrayInputStream(new byte[] {'a'})) {
                    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                        cancellation.cancel();
                        throw new SocketTimeoutException("Cancelled mirror");
                    }
                };
            }
        };
        File root = temporary.newFolder();
        FilePackManager manager = new FilePackManager(root, sources);
        assertThrows(CancellationException.class,
            () -> manager.download(MANIFEST, new FilePackManager.Cancellation(), (done, total, file) -> {}));
        assertEquals(List.of(mirror), attempts);
        assertNull(manager.validatedDirectory(MANIFEST));
        assertEquals(0, root.list().length);
    }

    @Test public void failedLargeMirrorDoesNotContaminateTheFallbackRanges() throws Exception {
        byte[] good = new byte[4 * 1024 * 1024 + 55];
        for (int i = 0; i < good.length; i++) good[i] = (byte) (i % 199);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(good));
        String mirror = "https://mirror.example.com/pack.zip";
        String origin = MANIFEST.files.get(0).url;
        var artifact = new FilePackManager.Artifact("pack.zip", origin, good.length, hash);
        var manifest = new FilePackManager.Manifest("rime", hash, List.of(artifact));
        FilePackManager.Source sources = new FilePackManager.Source() {
            @Override public List<String> downloadUrls(String url) { return List.of(mirror, url); }

            @Override public InputStream open(String url, FilePackManager.Cancellation cancellation) throws IOException {
                if (url.equals(mirror)) throw new SocketTimeoutException("Mirror full transfer timed out");
                throw new AssertionError("The origin supports byte ranges");
            }

            @Override public InputStream openRange(String url, long start, long end,
                                                   FilePackManager.Cancellation cancellation) {
                if (!url.equals(mirror)) return new ByteArrayInputStream(good, (int) start, (int) (end - start + 1));
                return new FilterInputStream(new ByteArrayInputStream(new byte[] {(byte) 255})) {
                    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                        int read = super.read(bytes, offset, length);
                        if (read < 0) throw new SocketTimeoutException("Mirror range stopped after one byte");
                        return read;
                    }
                };
            }
        };
        FilePackManager manager = new FilePackManager(temporary.newFolder(), sources);
        File installed = manager.download(manifest, new FilePackManager.Cancellation(), (done, total, name) -> {});
        assertArrayEquals(good, Files.readAllBytes(new File(installed, "pack.zip").toPath()));
        assertEquals(2, installed.list().length);
    }
}
