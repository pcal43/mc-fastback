/*
 * FastBack - Fast, incremental Minecraft backups powered by Git.
 * Copyright (C) 2022 pcal.net
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either version 2
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; If not, see <http://www.gnu.org/licenses/>.
 */

package net.pcal.fastback.common.utils;

import net.pcal.fastback.common.logging.Log4jLogger;
import net.pcal.fastback.common.logging.SystemLogger;
import net.pcal.fastback.common.logging.UserLogger;
import net.pcal.fastback.common.logging.UserMessage;
import org.apache.logging.log4j.LogManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class EnvironmentUtilsTest {

    @BeforeEach
    void setUp() {
        EnvironmentUtils.resetForTesting();
        SystemLogger.Singleton.register(new Log4jLogger(LogManager.getLogger("mocklogger")));
    }

    @AfterEach
    void tearDown() {
        EnvironmentUtils.resetForTesting();
        SystemLogger.Singleton.register(new Log4jLogger(LogManager.getLogger("mocklogger")));
    }

    @Test
    void cachesDetectedVersionsAcrossRepeatedChecks() {
        final AtomicInteger gitCalls = new AtomicInteger();
        final AtomicInteger gitLfsCalls = new AtomicInteger();
        EnvironmentUtils.setVersionRunnerForTesting(cmd -> {
            final String joined = String.join(" ", cmd);
            if ("git --version".equals(joined)) {
                gitCalls.incrementAndGet();
                return "git version 2.42.0";
            }
            if ("git lfs --version".equals(joined)) {
                gitLfsCalls.incrementAndGet();
                return "git-lfs/3.4.0";
            }
            throw new AssertionError("Unexpected command: " + joined);
        });

        final RecordingUserLogger ulog = new RecordingUserLogger();
        // Simulate repeated isNativeOk checks (e.g. Commands.gitOp + RepoImpl + InfoCommand)
        // and backup.properties version lookups.
        assertTrue(EnvironmentUtils.isNativeOk(true, ulog, false));
        assertTrue(EnvironmentUtils.isNativeOk(true, ulog, false));
        assertTrue(EnvironmentUtils.isNativeOk(true, ulog, true));
        assertEquals("git version 2.42.0", EnvironmentUtils.getGitVersion());
        assertEquals("git-lfs/3.4.0", EnvironmentUtils.getGitLfsVersion());

        assertEquals(1, gitCalls.get(), "git --version should only run once once detected");
        assertEquals(1, gitLfsCalls.get(), "git lfs --version should only run once once detected");
        assertEquals(1, ulog.messages.size());
        assertEquals("fastback.chat.native-info", ulog.messages.get(0).localized().key());
    }

    @Test
    void doesNotCacheMissingVersionsUntilInstalled() {
        final AtomicInteger gitCalls = new AtomicInteger();
        final AtomicInteger gitLfsCalls = new AtomicInteger();
        final AtomicReference<String> gitVersion = new AtomicReference<>(null);
        final AtomicReference<String> gitLfsVersion = new AtomicReference<>(null);

        EnvironmentUtils.setVersionRunnerForTesting(cmd -> {
            final String joined = String.join(" ", cmd);
            if ("git --version".equals(joined)) {
                gitCalls.incrementAndGet();
                return gitVersion.get();
            }
            if ("git lfs --version".equals(joined)) {
                gitLfsCalls.incrementAndGet();
                return gitLfsVersion.get();
            }
            throw new AssertionError("Unexpected command: " + joined);
        });

        final RecordingUserLogger ulog = new RecordingUserLogger();

        // Neither installed: non-verbose check fails without running git-lfs
        assertFalse(EnvironmentUtils.isNativeOk(true, ulog, false));
        assertEquals(1, gitCalls.get());
        assertEquals(0, gitLfsCalls.get());
        assertEquals("fastback.chat.native-git-not-installed", ulog.messages.get(0).localized().key());

        // User installs git, but not git-lfs yet
        gitVersion.set("git version 2.42.0");
        assertFalse(EnvironmentUtils.isNativeOk(true, ulog, false));
        assertEquals(2, gitCalls.get());
        assertEquals(1, gitLfsCalls.get());
        assertEquals("fastback.chat.native-lfs-not-installed", ulog.messages.get(1).localized().key());

        // User installs git-lfs: git is already cached, git-lfs is re-checked and now cached
        gitLfsVersion.set("git-lfs/3.4.0");
        assertTrue(EnvironmentUtils.isNativeOk(true, ulog, false));
        assertEquals(2, gitCalls.get());
        assertEquals(2, gitLfsCalls.get());

        // Subsequent checks hit the cache for both
        assertTrue(EnvironmentUtils.isNativeOk(true, ulog, false));
        assertEquals(2, gitCalls.get());
        assertEquals(2, gitLfsCalls.get());
    }

    @Test
    void verboseCheckReportsBothWhenGitMissing() {
        final AtomicInteger gitCalls = new AtomicInteger();
        final AtomicInteger gitLfsCalls = new AtomicInteger();
        EnvironmentUtils.setVersionRunnerForTesting(cmd -> {
            final String joined = String.join(" ", cmd);
            if ("git --version".equals(joined)) {
                gitCalls.incrementAndGet();
                return null;
            }
            if ("git lfs --version".equals(joined)) {
                gitLfsCalls.incrementAndGet();
                return null;
            }
            throw new AssertionError("Unexpected command: " + joined);
        });

        final RecordingUserLogger ulog = new RecordingUserLogger();
        assertFalse(EnvironmentUtils.isNativeOk(true, ulog, true));
        assertEquals(1, gitCalls.get());
        assertEquals(1, gitLfsCalls.get());
        assertEquals(2, ulog.messages.size());
        assertEquals("fastback.chat.native-info", ulog.messages.get(0).localized().key());
        assertEquals("fastback.chat.native-git-not-installed", ulog.messages.get(1).localized().key());
    }

    @Test
    void skipsVersionChecksWhenNativeGitDisabled() {
        final AtomicInteger calls = new AtomicInteger();
        EnvironmentUtils.setVersionRunnerForTesting(cmd -> {
            calls.incrementAndGet();
            return "unexpected";
        });

        final RecordingUserLogger ulog = new RecordingUserLogger();
        assertTrue(EnvironmentUtils.isNativeOk(false, ulog, true));
        assertEquals(0, calls.get());
        assertEquals(1, ulog.messages.size());
        assertEquals("fastback.chat.native-disabled", ulog.messages.get(0).localized().key());
    }

    @Test
    void cachesRealProcessVersionChecks() {
        final List<String> debugMessages = new ArrayList<>();
        SystemLogger.Singleton.register(new RecordingSystemLogger(debugMessages));

        final String firstGit = EnvironmentUtils.getGitVersion();
        assumeTrue(firstGit != null, "git is not installed in test environment");
        assertEquals(firstGit, EnvironmentUtils.getGitVersion());
        assertEquals(firstGit, EnvironmentUtils.getGitVersion());

        final long gitVersionRuns = debugMessages.stream()
                .filter("Executing git --version"::equals)
                .count();
        assertEquals(1, gitVersionRuns, "git --version should only be executed once");

        final String firstLfs = EnvironmentUtils.getGitLfsVersion();
        assumeTrue(firstLfs != null, "git-lfs is not installed in test environment");
        assertEquals(firstLfs, EnvironmentUtils.getGitLfsVersion());
        assertEquals(firstLfs, EnvironmentUtils.getGitLfsVersion());

        final long gitLfsVersionRuns = debugMessages.stream()
                .filter("Executing git lfs --version"::equals)
                .count();
        assertEquals(1, gitLfsVersionRuns, "git lfs --version should only be executed once");
    }

    private static final class RecordingUserLogger implements UserLogger {
        private final List<UserMessage> messages = new ArrayList<>();

        @Override
        public void message(UserMessage message) {
            messages.add(message);
        }

        @Override
        public void update(UserMessage message) {
        }

        @Override
        public void close() {
        }
    }

    private static final class RecordingSystemLogger implements SystemLogger {
        private final List<String> debugMessages;

        private RecordingSystemLogger(List<String> debugMessages) {
            this.debugMessages = debugMessages;
        }

        @Override
        public void setForceDebugEnabled(boolean debug) {
        }

        @Override
        public void error(String message) {
        }

        @Override
        public void error(String message, Throwable t) {
        }

        @Override
        public void warn(String message) {
        }

        @Override
        public void info(String message) {
        }

        @Override
        public void debug(String message) {
            debugMessages.add(message);
        }

        @Override
        public void debug(String message, Throwable t) {
            debugMessages.add(message);
        }
    }
}
