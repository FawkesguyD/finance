package finance;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import finance.model.User;
import finance.model.Wallet;
import finance.service.ConfigService;
import finance.storage.Storage;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MainPersistenceTest {
    @TempDir Path directory;

    @Test
    void restoresWalletOnlyAfterLoginAndExportsReport() throws Exception {
        var first =
                run(
                        String.join(
                                "\n",
                                "2",
                                "alice",
                                "sample-password",
                                "1",
                                "alice",
                                "sample-password",
                                "3",
                                "1",
                                "Salary",
                                "1",
                                "1",
                                "50.25",
                                "3",
                                "2",
                                "Food",
                                "5",
                                "1",
                                "10.00",
                                "2",
                                "1",
                                "3.25",
                                "0",
                                ""));
        assertEquals(0, first.exitCode(), first.output());
        assertTrue(first.output().contains("Expense recorded."), first.output());

        var root = directory.resolve(".finance");
        assertTrue(Files.isRegularFile(root.resolve("config.json")));
        assertFalse(Files.readString(root.resolve("data.json")).contains("sample-password"));
        var storage = new Storage(root);
        new ConfigService(storage);
        storage.loadState();
        assertEquals(
                storage.findByLogin("alice").orElseThrow().id(),
                storage.loadLastUserId().orElseThrow());

        var second =
                run(
                        String.join(
                                "\n",
                                "7",
                                "1",
                                "alice",
                                "incorrect",
                                "1",
                                "alice",
                                "sample-password",
                                "7",
                                "11",
                                ""));
        assertEquals(0, second.exitCode(), second.output());
        int rejected = second.output().indexOf("Invalid login or password.");
        int signedIn = second.output().indexOf("Signed in.");
        assertEquals(
                "Authorization",
                second.output()
                        .lines()
                        .map(String::strip)
                        .filter(line -> !line.isEmpty() && !line.startsWith("Personal Finance"))
                        .findFirst()
                        .orElseThrow(),
                second.output());
        assertTrue(rejected >= 0 && signedIn > rejected, second.output());
        assertFalse(
                hasLine(second.output().substring(0, signedIn), "Balance: +.*"), second.output());
        assertTrue(
                hasLine(second.output().substring(signedIn), "Balance: +47\\.00 RUB"),
                second.output());
        assertTrue(second.output().contains("Report exported:"), second.output());
        try (var files = Files.list(root.resolve("reports"))) {
            var reports = files.toList();
            assertEquals(1, reports.size());
            String report = Files.readString(reports.get(0));
            assertTrue(report.contains("Balance: 47.00"));
            assertTrue(report.contains("Limit: 10.00, Spent: 3.25, Remaining: 6.75"));
            assertFalse(report.contains("sample-password"));
        }
    }

    @Test
    void refusesToStartWithMalformedStateAndDoesNotOverwriteIt() throws Exception {
        assertEquals(0, run("0\n").exitCode());
        var file = directory.resolve(".finance/data.json");
        Files.writeString(file, "{\"users\":[");

        var failed = run("");
        assertEquals(1, failed.exitCode(), failed.output());
        assertTrue(failed.output().contains("Could not load dataFile"), failed.output());
        assertEquals("{\"users\":[", Files.readString(file));
    }

    @Test
    void keepsPreviousFinancialSnapshotIfSessionWriteFails() throws Exception {
        var storage = new Storage(directory);
        new ConfigService(storage);
        storage.loadState();
        storage.saveState();
        var data = directory.resolve("data.json");
        String previous = Files.readString(data);
        UUID id = UUID.randomUUID();
        storage.saveUser(new User(id, "alice", "test-hash"));
        storage.saveWallet(new Wallet(UUID.randomUUID(), id, List.of(), List.of(), List.of()));
        storage.saveLastUserId(id);
        var session = directory.resolve("session.json");
        Files.delete(session);
        Files.createDirectory(session);

        assertThrows(UncheckedIOException.class, storage::saveState);
        assertEquals(previous, Files.readString(data));
        try (var files = Files.list(directory)) {
            assertFalse(files.anyMatch(path -> path.getFileName().toString().endsWith(".tmp")));
        }
    }

    private Result run(String input) throws Exception {
        var log = Files.createTempFile(directory, "main-", ".log");
        var process = mainProcess().redirectOutput(log.toFile()).start();
        try {
            try (var stdin = process.getOutputStream()) {
                stdin.write(input.getBytes(UTF_8));
            }
            assertTrue(process.waitFor(15, TimeUnit.SECONDS), "Main did not terminate");
            return new Result(process.exitValue(), Files.readString(log));
        } finally {
            stop(process);
        }
    }

    @Test
    void editsAndRestoresWalletThroughCli() throws Exception {
        var original =
                run(
                        String.join(
                                "\n",
                                "help",
                                "2",
                                "A",
                                "secret",
                                "1",
                                "A",
                                "secret",
                                "help",
                                "3",
                                "1",
                                "Salary",
                                "1",
                                "1",
                                "10000",
                                "3",
                                "2",
                                "Food",
                                "3",
                                "2",
                                "Bus",
                                "5",
                                "1",
                                "1000",
                                "5",
                                "2",
                                "2000",
                                "2",
                                "1",
                                "700",
                                "2",
                                "1",
                                "100",
                                "2",
                                "1",
                                "200",
                                "2",
                                "1",
                                "100",
                                "2",
                                "2",
                                "500",
                                "12",
                                "2",
                                "Groceries",
                                "5",
                                "1",
                                "1500",
                                "12",
                                "/back",
                                "7",
                                "13",
                                "10",
                                "0",
                                ""));
        assertEquals(0, original.exitCode(), original.output());
        for (String expected :
                List.of(
                        "Budget reached 80%",
                        "Budget reached 100%",
                        "Budget exceeded",
                        "Snapshot exported:",
                        "Operation cancelled",
                        "Example:")) {
            assertTrue(original.output().contains(expected), original.output());
        }
        String groceryBudget =
                "1500\\.00 RUB +1100\\.00 RUB +400\\.00 RUB +Groceries / within limit";
        assertTrue(hasLine(original.output(), "Balance: +8400\\.00 RUB"), original.output());
        assertTrue(hasLine(original.output(), groceryBudget), original.output());
        String exportPrefix = "[SUCCESS] Snapshot exported: ";
        String path =
                original.output()
                        .lines()
                        .map(String::strip)
                        .filter(s -> s.startsWith(exportPrefix))
                        .findFirst()
                        .orElseThrow()
                        .substring(exportPrefix.length());
        var restored =
                run(
                        String.join(
                                "\n",
                                "2",
                                "B",
                                "password",
                                "1",
                                "B",
                                "password",
                                "14",
                                path,
                                "no",
                                "7",
                                "14",
                                path,
                                "YES",
                                "14",
                                path,
                                "YES",
                                "7",
                                "0",
                                ""));
        assertEquals(0, restored.exitCode(), restored.output());
        assertTrue(hasLine(restored.output(), "Balance: +0\\.00 RUB"), restored.output());
        assertEquals(
                2,
                restored.output()
                        .lines()
                        .map(String::strip)
                        .filter("[SUCCESS] Wallet imported."::equals)
                        .count());
        assertTrue(hasLine(restored.output(), "Balance: +8400\\.00 RUB"), restored.output());
        var again = run("1\nB\npassword\n7\n0\n");
        assertEquals(0, again.exitCode(), again.output());
        assertTrue(hasLine(again.output(), groceryBudget), again.output());
    }

    private static boolean hasLine(String output, String pattern) {
        return output.lines().map(String::strip).anyMatch(line -> line.matches(pattern));
    }

    @Test
    void excludesSecondMainUntilHolderTerminates() throws Exception {
        Path log = directory.resolve("holder.log");
        var holder = mainProcess().redirectOutput(log.toFile()).start();
        try {
            awaitOutput(holder, log, "Authorization");
            var contender = run("0\n");
            assertEquals(1, contender.exitCode(), contender.output());
            assertTrue(contender.output().contains("already in use"), contender.output());
            assertFalse(Files.exists(directory.resolve(".finance/data.json")));
        } finally {
            stop(holder);
        }
        assertEquals(0, run("0\n").exitCode());
    }

    @Test
    void failedLogoutKeepsSessionAndRetryPersistsBeforeExit() throws Exception {
        Path log = directory.resolve("logout.log");
        var process = mainProcess().redirectOutput(log.toFile()).start();
        try {
            awaitOutput(process, log, "Authorization");
            Path session = directory.resolve(".finance/session.json");
            Files.createDirectory(session); // Prevent the session snapshot from being committed.
            var stdin = process.getOutputStream();
            stdin.write(
                    "2\nalice\nsample-password\n1\nalice\nsample-password\n3\n1\nSalary\n10\n"
                            .getBytes(UTF_8));
            stdin.flush();
            awaitOutput(process, log, "Could not save sessionFile");
            assertFalse(Files.readString(log).contains("Signed out."));
            Files.delete(session);
            stdin.write("10\n".getBytes(UTF_8));
            stdin.flush();
            awaitOutput(process, log, "Signed out.");
            Path data = directory.resolve(".finance/data.json");
            assertTrue(Files.readString(data).contains("Salary"));
            Files.setLastModifiedTime(data, java.nio.file.attribute.FileTime.fromMillis(1000000));
            var savedTime = Files.getLastModifiedTime(data);
            stdin.close();
            assertTrue(process.waitFor(15, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue(), Files.readString(log));
            assertEquals(
                    savedTime,
                    Files.getLastModifiedTime(data),
                    "final logout rewrote the snapshot");
        } finally {
            stop(process);
        }
    }

    @Test
    void missingDatabaseWithExistingSessionIsNotRecreated() throws Exception {
        assertEquals(0, run("0\n").exitCode());
        Path data = directory.resolve(".finance/data.json");
        Path session = directory.resolve(".finance/session.json");
        String hint = Files.readString(session);
        Files.delete(data);
        var result = run("0\n");
        assertEquals(1, result.exitCode(), result.output());
        assertTrue(result.output().contains("Could not load dataFile"), result.output());
        assertFalse(Files.exists(data));
        assertEquals(hint, Files.readString(session));
    }

    private ProcessBuilder mainProcess() throws Exception {
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        var classes =
                Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return new ProcessBuilder(java.toString(), "-cp", classes.toString(), "finance.Main")
                .directory(directory.toFile())
                .redirectErrorStream(true);
    }

    private static void awaitOutput(Process process, Path log, String expected) throws Exception {
        long start = System.nanoTime();
        while (process.isAlive() && System.nanoTime() - start < TimeUnit.SECONDS.toNanos(15)) {
            if (Files.readString(log).contains(expected)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Expected " + expected + ": " + Files.readString(log));
    }

    private static void stop(Process process) throws InterruptedException {
        if (process.isAlive()) assertTrue(process.destroyForcibly().waitFor(15, TimeUnit.SECONDS));
    }

    private record Result(int exitCode, String output) {}
}
