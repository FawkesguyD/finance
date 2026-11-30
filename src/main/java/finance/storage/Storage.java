package finance.storage;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

import finance.model.Budget;
import finance.model.Category;
import finance.model.Config;
import finance.model.FinanceReport;
import finance.model.Transaction;
import finance.model.TransactionType;
import finance.model.User;
import finance.model.Wallet;
import finance.repository.ConfigRepository;
import finance.repository.ReportRepository;
import finance.repository.SessionRepository;
import finance.repository.UserRepository;
import finance.repository.WalletRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;

public final class Storage
        implements UserRepository,
                WalletRepository,
                ConfigRepository,
                SessionRepository,
                ReportRepository {
    private static final String CONFIG_FILE = "config.json";
    private final Path root;
    private final Map<UUID, User> users = new LinkedHashMap<>();
    private Map<UUID, Wallet> wallets = new LinkedHashMap<>();
    private Config config;
    private UUID lastUserId;
    private Targets loadedTargets;
    private boolean staleSession;

    public Storage() {
        root = null;
    }

    public Storage(Path root) {
        Path requested = root.toAbsolutePath().normalize();
        try {
            // The caller chooses the root. Resolve aliases above it (e.g. /var on macOS).
            Path parent = requested.getParent();
            this.root =
                    parent == null
                            ? requested
                            : resolveRootParent(parent).resolve(requested.getFileName());
            Path path = this.root.resolve(CONFIG_FILE);
            if (fileExists(path)) {
                Map<?, ?> json =
                        Json.readObject(
                                path,
                                "currency",
                                "locale",
                                "dataFile",
                                "sessionFile",
                                "reportsDirectory");
                config =
                        new Config(
                                text(json, "currency"),
                                text(json, "locale"),
                                text(json, "dataFile"),
                                text(json, "sessionFile"),
                                text(json, "reportsDirectory"));
            }
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            throw failure("load configuration", requested.resolve(CONFIG_FILE));
        }
    }

    @Override
    public void saveUser(User user) {
        users.put(user.id(), user);
    }

    @Override
    public Optional<User> findUserById(UUID id) {
        return Optional.ofNullable(users.get(id));
    }

    @Override
    public Optional<User> findByLogin(String login) {
        return users.values().stream().filter(user -> user.login().equals(login)).findFirst();
    }

    @Override
    public boolean existsByLogin(String login) {
        return findByLogin(login).isPresent();
    }

    @Override
    public List<User> findAllUsers() {
        return List.copyOf(users.values());
    }

    @Override
    public void saveWallet(Wallet wallet) {
        wallets.put(wallet.id(), wallet);
    }

    @Override
    public void saveAll(List<Wallet> updates) {
        Map<UUID, Wallet> updated = new LinkedHashMap<>(wallets);
        for (Wallet wallet : updates) {
            updated.put(wallet.id(), wallet);
        }
        wallets = updated;
    }

    @Override
    public Optional<Wallet> findWalletById(UUID id) {
        return Optional.ofNullable(wallets.get(id));
    }

    @Override
    public Optional<Wallet> findByOwnerId(UUID ownerId) {
        return wallets.values().stream()
                .filter(wallet -> wallet.ownerId().equals(ownerId))
                .findFirst();
    }

    @Override
    public List<Wallet> findAllWallets() {
        return List.copyOf(wallets.values());
    }

    @Override
    public Config loadConfig() {
        if (config == null) {
            throw new IllegalStateException("Configuration does not exist.");
        }
        return config;
    }

    @Override
    public void saveConfig(Config config) {
        if (root != null) {
            Path path = root.resolve(CONFIG_FILE);
            try {
                targets(config);
                writeAtomically(
                        path,
                        Json.write(
                                Map.of(
                                        "currency",
                                        config.currency(),
                                        "locale",
                                        config.locale(),
                                        "dataFile",
                                        config.dataFile(),
                                        "sessionFile",
                                        config.sessionFile(),
                                        "reportsDirectory",
                                        config.reportsDirectory())));
            } catch (IOException
                    | IllegalArgumentException
                    | NullPointerException
                    | SecurityException e) {
                throw failure("save configuration", path);
            }
        }
        this.config = config;
    }

    @Override
    public boolean exists() {
        return config != null;
    }

    @Override
    public Optional<UUID> loadLastUserId() {
        return Optional.ofNullable(lastUserId);
    }

    @Override
    public void saveLastUserId(UUID userId) {
        lastUserId = userId;
        staleSession = false;
    }

    public void loadState() {
        if (root == null) {
            return;
        }
        // A failed load must not arm a later save, even if the caller catches the error.
        loadedTargets = null;
        String source = "configured storage paths";
        try {
            Targets paths = targets(loadConfig());
            source = "dataFile";
            List<User> storedUsers = List.of();
            List<Wallet> storedWallets = List.of();
            if (fileExists(paths.data())) {
                Map<?, ?> data = Json.readObject(paths.data(), "users", "wallets");
                storedUsers = records(data, "users", Storage::decodeUser);
                storedWallets = records(data, "wallets", Storage::decodeWallet);
            } else if (fileExists(paths.session())) {
                throw new IOException("Missing database for existing session file.");
            }
            Snapshot snapshot = snapshot(storedUsers, storedWallets);

            source = "sessionFile";
            UUID hint = null;
            if (fileExists(paths.session())) {
                Map<?, ?> session = Json.readObject(paths.session(), "lastUserId");
                if (session.get("lastUserId") != null) {
                    hint = uuid(session, "lastUserId");
                }
            }
            // Ignore a hint from a different data file. Leave it on disk until a new sign-in.
            staleSession = hint != null && !snapshot.users().containsKey(hint);
            lastUserId = staleSession ? null : hint;
            users.clear();
            users.putAll(snapshot.users());
            wallets = snapshot.wallets();
            loadedTargets = paths;
        } catch (IOException | IllegalArgumentException | DateTimeException | SecurityException e) {
            throw failure("load " + source, root);
        }
    }

    public void saveState() {
        if (root == null) {
            return;
        }
        String destination = "configured storage paths";
        try {
            Targets paths = targets(loadConfig());
            if (loadedTargets == null
                    || !paths.data().equals(loadedTargets.data())
                    || !paths.session().equals(loadedTargets.session())) {
                throw new IllegalStateException("Load the configured state before saving it.");
            }
            destination = "dataFile";
            snapshot(users.values(), wallets.values());
            String data =
                    Json.write(
                            Map.of(
                                    "users",
                                    users.values().stream().map(Storage::encodeUser).toList(),
                                    "wallets",
                                    wallets.values().stream().map(Storage::encodeWallet).toList()));

            // Commit the hint first: if either write fails, the previous financial snapshot
            // survives.
            try (PendingWrite dataWrite = new PendingWrite(paths.data())) {
                dataWrite.stage(data);
                if (!staleSession) {
                    destination = "sessionFile";
                    require(lastUserId == null || users.containsKey(lastUserId));
                    writeAtomically(
                            paths.session(),
                            Json.write(
                                    Collections.singletonMap(
                                            "lastUserId",
                                            lastUserId == null ? null : lastUserId.toString())));
                }
                destination = "dataFile";
                dataWrite.commit();
            }
        } catch (IOException
                | IllegalArgumentException
                | NullPointerException
                | SecurityException e) {
            throw failure("save " + destination, root);
        }
    }

    @Override
    public Path exportReport(FinanceReport report) {
        if (root == null) {
            throw new UncheckedIOException(new IOException("Report export requires file storage."));
        }
        try {
            Path directory = targets(loadConfig()).reports();
            Path path;
            do {
                path = directory.resolve("report-" + UUID.randomUUID() + ".txt");
            } while (fileExists(path));

            StringBuilder text =
                    new StringBuilder("Finance report\n")
                            .append("Income: ")
                            .append(report.income())
                            .append('\n')
                            .append("Expenses: ")
                            .append(report.expenses())
                            .append('\n')
                            .append("Balance: ")
                            .append(report.balance())
                            .append('\n')
                            .append("\nCategory totals:\n");
            for (FinanceReport.CategoryTotal entry : report.categoryTotals()) {
                text.append(reportCategory(entry.category()))
                        .append(": ")
                        .append(entry.total())
                        .append('\n');
            }
            text.append("\nBudgets:\n");
            for (FinanceReport.BudgetStatistics entry : report.budgets()) {
                text.append(reportCategory(entry.category()))
                        .append(": Limit: ")
                        .append(entry.limit())
                        .append(", Spent: ")
                        .append(entry.spent())
                        .append(", Remaining: ")
                        .append(entry.remaining())
                        .append('\n');
            }
            writeAtomically(path, text.toString());
            return path;
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            throw failure("export report to reportsDirectory", root);
        }
    }

    private static String reportCategory(Category category) {
        return Json.write(category.name()) + " (" + category.type() + ", " + category.id() + ")";
    }

    private static final int SNAPSHOT_BYTES = 2 * 1024 * 1024;
    private static final String SNAPSHOT_FORMAT = "wallet-v1";

    @Override
    public Path exportSnapshot(UUID ownerId) {
        try {
            require(root != null && config != null);
            Wallet wallet = findByOwnerId(ownerId).orElseThrow(IllegalArgumentException::new);
            validatePortable(wallet);
            Map<String, Object> json = new LinkedHashMap<>(encodeContents(wallet));
            json.put("format", SNAPSHOT_FORMAT);
            String contents = Json.write(json);
            require(contents.getBytes(UTF_8).length <= SNAPSHOT_BYTES);
            Path path = targets(config).reports().resolve("wallet-" + UUID.randomUUID() + ".json");
            writeAtomically(path, contents);
            return path;
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            throw failure("export wallet snapshot", root);
        }
    }

    @Override
    public void importSnapshot(UUID ownerId, Path path) {
        try {
            Wallet current = findByOwnerId(ownerId).orElseThrow(IllegalArgumentException::new);
            Path source =
                    path.isAbsolute() || root == null ? path.toAbsolutePath() : root.resolve(path);
            require(Files.isRegularFile(source, NOFOLLOW_LINKS));
            byte[] bytes;
            try (var stream = Files.newInputStream(source, NOFOLLOW_LINKS)) {
                bytes = stream.readNBytes(SNAPSHOT_BYTES + 1);
            }
            require(bytes.length <= SNAPSHOT_BYTES);
            Map<?, ?> json =
                    Json.parseObject(
                            UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(),
                            "format",
                            "categories",
                            "transactions",
                            "budgets");
            require(SNAPSHOT_FORMAT.equals(json.get("format")));
            Wallet replacement =
                    decodeContents(
                            json,
                            current.id(),
                            ownerId,
                            value -> {
                                require(value.length() <= 128);
                                return new BigDecimal(value);
                            });
            validatePortable(replacement);
            saveWallet(replacement);
        } catch (IOException | IllegalArgumentException | DateTimeException | SecurityException e) {
            throw failure("import wallet snapshot", root);
        }
    }

    private static void validatePortable(Wallet wallet) {
        validateContents(wallet);
        Map<TransactionType, Set<String>> names = new LinkedHashMap<>();
        for (Category category : wallet.categories()) {
            String name = category.name();
            require(
                    name.length() <= 1024
                            && name.equals(name.strip())
                            && names.computeIfAbsent(
                                            category.type(),
                                            ignored -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER))
                                    .add(name));
        }
        wallet.transactions().forEach(tx -> validatePortableAmount(tx.amount()));
        wallet.budgets().forEach(budget -> validatePortableAmount(budget.limit()));
    }

    private static void validatePortableAmount(BigDecimal amount) {
        // A short exponent can otherwise trigger enormous allocations in subsequent balance
        // arithmetic.
        require(amount.precision() <= 100 && Math.abs((long) amount.scale()) <= 100);
    }

    private record Targets(Path data, Path session, Path reports) {}

    private Targets targets(Config config) throws IOException {
        Path data = resolveTarget(config.dataFile());
        Path session = resolveTarget(config.sessionFile());
        Path reports = resolveTarget(config.reportsDirectory());
        List<Path> paths =
                List.of(
                        root.resolve(CONFIG_FILE),
                        root.resolve(StorageLock.FILE_NAME),
                        data,
                        session,
                        reports);
        for (int i = 0; i < paths.size(); i++) {
            for (int j = 0; j < i; j++) {
                require(!overlap(paths.get(i), paths.get(j)));
            }
        }
        return new Targets(data, session, reports);
    }

    private Path resolveTarget(String configured) {
        Path relative = root.getFileSystem().getPath(configured).normalize();
        Path resolved = root.resolve(relative);
        require(
                !configured.isBlank()
                        && relative.getRoot() == null
                        && !relative.startsWith("..")
                        && resolved.startsWith(root)
                        && !resolved.equals(root));
        return resolved;
    }

    private static boolean overlap(Path a, Path b) {
        // Also keep roles distinct on case-insensitive and Unicode-normalizing filesystems.
        for (int i = 0; i < Math.min(a.getNameCount(), b.getNameCount()); i++) {
            String first = Normalizer.normalize(a.getName(i).toString(), Normalizer.Form.NFC);
            String second = Normalizer.normalize(b.getName(i).toString(), Normalizer.Form.NFC);
            if (!first.equalsIgnoreCase(second)) {
                return false;
            }
        }
        return true;
    }

    private static Path resolveRootParent(Path path) throws IOException {
        try {
            return path.toRealPath();
        } catch (NoSuchFileException e) {
            if (path.getParent() == null) {
                throw e;
            }
            return resolveRootParent(path.getParent()).resolve(path.getFileName());
        }
    }

    private static boolean fileExists(Path target) throws IOException {
        Path current = target.getRoot();
        for (Path component : target) {
            current = current.resolve(component);
            BasicFileAttributes attributes;
            try {
                attributes =
                        Files.readAttributes(current, BasicFileAttributes.class, NOFOLLOW_LINKS);
            } catch (NoSuchFileException e) {
                return false;
            }
            boolean needsDirectory = !current.equals(target);
            if (attributes.isSymbolicLink()
                    || !(needsDirectory ? attributes.isDirectory() : attributes.isRegularFile())) {
                throw new IOException("Unexpected path type.");
            }
        }
        return true;
    }

    private static UncheckedIOException failure(String action, Path context) {
        // Underlying parser/provider messages can embed persisted values, including credentials.
        return new UncheckedIOException(
                "Could not " + action + " at " + context + ".",
                new IOException("Invalid storage contents or filesystem operation failed."));
    }

    private static void writeAtomically(Path target, String text) throws IOException {
        try (PendingWrite write = new PendingWrite(target)) {
            write.stage(text);
            write.commit();
        }
    }

    private static final class PendingWrite implements AutoCloseable {
        private final Path target;
        private final Path temporary;
        private boolean committed;

        private PendingWrite(Path target) throws IOException {
            this.target = target;
            fileExists(target);
            Files.createDirectories(target.getParent());
            temporary = Files.createTempFile(target.getParent(), ".finance-", ".tmp");
        }

        private void stage(String text) throws IOException {
            Files.writeString(temporary, text, UTF_8);
            try (FileChannel file = FileChannel.open(temporary, WRITE)) {
                file.force(true);
            }
        }

        private void commit() throws IOException {
            Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING);
            committed = true;
        }

        @Override
        public void close() {
            if (!committed) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException | SecurityException ignored) {
                    // Preserve the original write failure if cleanup also fails.
                }
            }
        }
    }

    private record Snapshot(Map<UUID, User> users, Map<UUID, Wallet> wallets) {}

    private static Snapshot snapshot(Iterable<User> storedUsers, Iterable<Wallet> storedWallets) {
        Map<UUID, User> users = new LinkedHashMap<>();
        Map<UUID, Wallet> wallets = new LinkedHashMap<>();
        Set<String> logins = new HashSet<>();
        Set<UUID> owners = new HashSet<>();
        for (User user : storedUsers) {
            require(
                    user.id() != null
                            && !user.login().isBlank()
                            && user.login().equals(user.login().strip())
                            && !user.passwordHash().isBlank()
                            && logins.add(user.login())
                            && users.putIfAbsent(user.id(), user) == null);
        }
        for (Wallet wallet : storedWallets) {
            require(
                    wallet.id() != null
                            && users.containsKey(wallet.ownerId())
                            && owners.add(wallet.ownerId())
                            && wallets.putIfAbsent(wallet.id(), wallet) == null);
            validateContents(wallet);
        }
        require(owners.size() == users.size());
        return new Snapshot(users, wallets);
    }

    private static void validateContents(Wallet wallet) {
        Map<UUID, TransactionType> categories = new LinkedHashMap<>();
        for (Category category : wallet.categories()) {
            require(
                    category.id() != null
                            && !category.name().isBlank()
                            && category.type() != null
                            && categories.putIfAbsent(category.id(), category.type()) == null);
        }
        Set<UUID> transactionIds = new HashSet<>();
        for (Transaction transaction : wallet.transactions()) {
            require(
                    transaction.id() != null
                            && transactionIds.add(transaction.id())
                            && transaction.type() != null
                            && categories.get(transaction.categoryId()) == transaction.type()
                            && transaction.amount().signum() > 0
                            && transaction.createdAt() != null);
        }
        Set<UUID> budgetCategories = new HashSet<>();
        for (Budget budget : wallet.budgets()) {
            require(
                    categories.get(budget.categoryId()) == TransactionType.EXPENSE
                            && budgetCategories.add(budget.categoryId())
                            && budget.limit().signum() > 0);
        }
    }

    private static User decodeUser(Object value) {
        Map<?, ?> user = object(value, "id", "login", "passwordHash");
        return new User(uuid(user, "id"), text(user, "login"), text(user, "passwordHash"));
    }

    private static Wallet decodeWallet(Object value) {
        Map<?, ?> wallet = object(value, "id", "ownerId", "categories", "transactions", "budgets");
        return decodeContents(wallet, uuid(wallet, "id"), uuid(wallet, "ownerId"), BigDecimal::new);
    }

    private static Wallet decodeContents(
            Map<?, ?> wallet, UUID id, UUID owner, Function<String, BigDecimal> decimal) {
        return new Wallet(
                id,
                owner,
                records(
                        wallet,
                        "transactions",
                        entry -> {
                            Map<?, ?> tx =
                                    object(
                                            entry,
                                            "id",
                                            "categoryId",
                                            "type",
                                            "amount",
                                            "createdAt");
                            return new Transaction(
                                    uuid(tx, "id"),
                                    uuid(tx, "categoryId"),
                                    type(tx),
                                    decimal.apply(text(tx, "amount")),
                                    Instant.parse(text(tx, "createdAt")));
                        }),
                records(
                        wallet,
                        "categories",
                        entry -> {
                            Map<?, ?> category = object(entry, "id", "name", "type");
                            return new Category(
                                    uuid(category, "id"), text(category, "name"), type(category));
                        }),
                records(
                        wallet,
                        "budgets",
                        entry -> {
                            Map<?, ?> budget = object(entry, "categoryId", "limit");
                            return new Budget(
                                    uuid(budget, "categoryId"),
                                    decimal.apply(text(budget, "limit")));
                        }));
    }

    private static Map<String, ?> encodeUser(User user) {
        return Map.of(
                "id",
                user.id().toString(),
                "login",
                user.login(),
                "passwordHash",
                user.passwordHash());
    }

    private static Map<String, ?> encodeWallet(Wallet wallet) {
        Map<String, Object> json = new LinkedHashMap<>(encodeContents(wallet));
        json.put("id", wallet.id().toString());
        json.put("ownerId", wallet.ownerId().toString());
        return json;
    }

    private static Map<String, ?> encodeContents(Wallet wallet) {
        return Map.of(
                "categories",
                wallet.categories().stream()
                        .map(
                                category ->
                                        Map.of(
                                                "id",
                                                category.id().toString(),
                                                "name",
                                                category.name(),
                                                "type",
                                                category.type().name()))
                        .toList(),
                "transactions",
                wallet.transactions().stream()
                        .map(
                                tx ->
                                        Map.of(
                                                "id",
                                                tx.id().toString(),
                                                "categoryId",
                                                tx.categoryId().toString(),
                                                "type",
                                                tx.type().name(),
                                                "amount",
                                                tx.amount().toString(),
                                                "createdAt",
                                                tx.createdAt().toString()))
                        .toList(),
                "budgets",
                wallet.budgets().stream()
                        .map(
                                budget ->
                                        Map.of(
                                                "categoryId",
                                                budget.categoryId().toString(),
                                                "limit",
                                                budget.limit().toString()))
                        .toList());
    }

    private static Map<?, ?> object(Object value, String... fields) {
        if (value instanceof Map<?, ?> map
                && map.size() == fields.length
                && map.keySet().containsAll(List.of(fields))) {
            return map;
        }
        throw new IllegalArgumentException("Unexpected JSON object fields.");
    }

    private static <T> List<T> records(Map<?, ?> object, String key, Function<Object, T> decode) {
        if (object.get(key) instanceof List<?> values) {
            return values.stream().map(decode).toList();
        }
        throw new IllegalArgumentException("Expected an array.");
    }

    private static String text(Map<?, ?> object, String key) {
        if (object.get(key) instanceof String value) {
            return value;
        }
        throw new IllegalArgumentException("Expected a string.");
    }

    private static UUID uuid(Map<?, ?> object, String key) {
        String value = text(object, key);
        UUID id = UUID.fromString(value);
        require(id.toString().equalsIgnoreCase(value));
        return id;
    }

    private static TransactionType type(Map<?, ?> object) {
        return TransactionType.valueOf(text(object, "type"));
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalArgumentException("Invalid storage path or data.");
        }
    }

    /** The schema needs only objects, arrays, strings, and a null session hint. */
    private static final class Json {
        private final String input;
        private int position;

        private Json(String input) {
            this.input = input;
        }

        private static Map<?, ?> readObject(Path path, String... fields) throws IOException {
            return parseObject(Files.readString(path, UTF_8), fields);
        }

        private static Map<?, ?> parseObject(String input, String... fields) {
            Json parser = new Json(input);
            Object value = parser.value(0);
            parser.whitespace();
            require(parser.position == parser.input.length());
            return object(value, fields);
        }

        private Object value(int depth) {
            require(depth <= 16);
            whitespace();
            require(position < input.length());
            if (take('{')) {
                Map<String, Object> map = new LinkedHashMap<>();
                if (!take('}')) {
                    do {
                        String key = string();
                        require(take(':') && !map.containsKey(key));
                        map.put(key, value(depth + 1));
                    } while (take(','));
                    require(take('}'));
                }
                return map;
            }
            if (take('[')) {
                List<Object> list = new ArrayList<>();
                if (!take(']')) {
                    do {
                        list.add(value(depth + 1));
                    } while (take(','));
                    require(take(']'));
                }
                return list;
            }
            if (input.startsWith("null", position)) {
                position += 4;
                return null;
            }
            return string();
        }

        private String string() {
            require(take('"'));
            StringBuilder result = new StringBuilder();
            while (position < input.length()) {
                char c = input.charAt(position++);
                if (c == '"') {
                    return result.toString();
                }
                require(c >= ' ');
                if (c == '\\') {
                    require(position < input.length());
                    c =
                            switch (input.charAt(position++)) {
                                case '"' -> '"';
                                case '\\' -> '\\';
                                case '/' -> '/';
                                case 'b' -> '\b';
                                case 'f' -> '\f';
                                case 'n' -> '\n';
                                case 'r' -> '\r';
                                case 't' -> '\t';
                                case 'u' -> unicode();
                                default ->
                                        throw new IllegalArgumentException("Invalid JSON escape.");
                            };
                }
                result.append(c);
            }
            throw new IllegalArgumentException("Unterminated JSON string.");
        }

        private char unicode() {
            require(input.length() - position >= 4);
            int code = 0;
            for (int i = 0; i < 4; i++) {
                char c = input.charAt(position++);
                int digit = Character.digit(c, 16);
                require(c < 128 && digit >= 0);
                code = (code << 4) | digit;
            }
            return (char) code;
        }

        private void whitespace() {
            while (position < input.length() && " \t\r\n".indexOf(input.charAt(position)) >= 0) {
                position++;
            }
        }

        private boolean take(char expected) {
            whitespace();
            if (position < input.length() && input.charAt(position) == expected) {
                position++;
                return true;
            }
            return false;
        }

        private static String write(Object value) {
            StringBuilder result = new StringBuilder();
            append(result, value);
            return result.toString();
        }

        private static void append(StringBuilder out, Object value) {
            if (value instanceof Map<?, ?> map) {
                out.append('{');
                String separator = "";
                for (var entry : map.entrySet()) {
                    out.append(separator);
                    append(out, entry.getKey());
                    out.append(':');
                    append(out, entry.getValue());
                    separator = ",";
                }
                out.append('}');
            } else if (value instanceof List<?> list) {
                out.append('[');
                String separator = "";
                for (Object item : list) {
                    out.append(separator);
                    append(out, item);
                    separator = ",";
                }
                out.append(']');
            } else if (value instanceof String text) {
                out.append('"');
                for (int i = 0; i < text.length(); i++) {
                    char c = text.charAt(i);
                    if (c == '"' || c == '\\') {
                        out.append('\\').append(c);
                    } else if (Character.isHighSurrogate(c)
                            && i + 1 < text.length()
                            && Character.isLowSurrogate(text.charAt(i + 1))) {
                        out.append(c).append(text.charAt(++i));
                    } else if (c < ' ' || Character.isSurrogate(c)) {
                        out.append("\\u").append(Integer.toHexString(0x10000 | c).substring(1));
                    } else {
                        out.append(c);
                    }
                }
                out.append('"');
            } else {
                require(value == null);
                out.append("null");
            }
        }
    }
}
