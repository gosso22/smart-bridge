package com.smartbridge.core.sync.event;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/**
 * The event sync bookmark, one per CHW account, in a small properties file
 * ({@code <providerId>=<serverVersion>}). Written to a temporary file and moved into place, so a
 * crash mid-write never leaves a broken cursor.
 */
public class EventCursorStore {

    private final Path file;

    public EventCursorStore(Path file) {
        this.file = file;
    }

    public synchronized long load(String providerId) {
        Properties p = read();
        String v = p.getProperty(providerId);
        if (v == null || v.isBlank()) {
            return 0L;
        }
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("The event cursor for a provider is not a number; fix or delete " + file, e);
        }
    }

    public synchronized void save(String providerId, long serverVersion) {
        Properties p = read();
        p.setProperty(providerId, Long.toString(serverVersion));
        try {
            Path dir = file.toAbsolutePath().getParent();
            Files.createDirectories(dir);
            Path tmp = Files.createTempFile(dir, "event-cursor", ".tmp");
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                p.store(w, "UCS event sync cursor per provider (serverVersion, an opaque counter)");
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not save the event cursor to " + file, e);
        }
    }

    private Properties read() {
        Properties p = new Properties();
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                p.load(r);
            } catch (IOException e) {
                throw new UncheckedIOException("Could not read the event cursor " + file, e);
            }
        }
        return p;
    }
}
