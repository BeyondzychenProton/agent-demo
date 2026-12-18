package com.beyondzy.demo.config.chat;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChatFileSettingsTest {
    @TempDir Path root;

    @Test void disabledNeedsNoEnvironment() throws Exception {
        var settings = ChatFileSettings.validate(false, false, "", "", "", null, null);
        assertFalse(settings.enabled());
        assertFalse(settings.downloadEnabled());
    }

    @Test void invalidAndOverlappingRootsFailBeforeDatabaseAccess() throws Exception {
        var nested = Files.createDirectory(root.resolve("nested"));
        for (String candidate : new String[]{"", "relative", nested.toString(), root.toString()}) {
            assertThrows(IllegalStateException.class, () -> ChatFileSettings.validate(false, true,
                    candidate, "", root.toString(), null, null));
        }
    }

    @Test void stateCannotBeAdoptedOrRebound() throws Exception {
        var old = Files.createDirectory(root.resolve("old"));
        Files.createDirectory(old.resolve("agent"));
        assertThrows(IllegalStateException.class, () -> ChatFileSettings.bindState(old, "one"));
        var state = Files.createDirectory(root.resolve("new"));
        ChatFileSettings.bindState(state, "one");
        ChatFileSettings.bindState(state, "one");
        assertThrows(IllegalStateException.class, () -> ChatFileSettings.bindState(state, "two"));
    }
}
