/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.pinyin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** Owns the supplied stream and an isolated temporary directory, never a caller's file. */
public final class DictionaryImportStaging {
    private DictionaryImportStaging() { }

    @FunctionalInterface
    public interface Importer<T> { T read(File staged) throws Exception; }

    public static <T> T withFile(File cache, InputStream input, String name, Importer<T> importer)
            throws Exception {
        try (InputStream owned = input) {
            validateName(name);
            Path directory = Files.createTempDirectory(cache.toPath(), "pinyin-import-");
            Path staged = directory.resolve(name);
            Throwable failure = null;
            try {
                Files.copy(owned, staged);
                return importer.read(staged.toFile());
            } catch (Exception | Error e) {
                failure = e;
                throw e;
            } finally {
                // Converters may create a sibling .txt here. Own this private directory's
                // immediate files, but never recursively traverse a directory or follow a link.
                try {
                    try (var children = Files.newDirectoryStream(directory)) {
                        for (Path child : children) {
                            if (Files.isDirectory(child, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                                throw new IOException("Unexpected directory in dictionary staging");
                            Files.deleteIfExists(child);
                        }
                    }
                    Files.delete(directory);
                } catch (IOException e) {
                    if (failure != null) failure.addSuppressed(e);
                    else throw e;
                }
            }
        }
    }

    private static void validateName(String name) throws IOException {
        if (name == null || name.isEmpty() || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                || name.indexOf(':') >= 0 || name.endsWith(" ") || name.endsWith("."))
            throw new IOException("Invalid dictionary file name");
        for (int i = 0; i < name.length(); i++) {
            if (Character.isISOControl(name.charAt(i))) throw new IOException("Invalid dictionary file name");
        }
        String suffix = name.endsWith(".dict.disable") ? ".dict.disable"
                : name.endsWith(".dict") ? ".dict" : name.endsWith(".txt") ? ".txt"
                : name.endsWith(".scel") ? ".scel" : name.endsWith(".zip") ? ".zip" : null;
        if (suffix == null || name.length() <= suffix.length())
            throw new IOException("Unsupported dictionary file name");
    }
}
