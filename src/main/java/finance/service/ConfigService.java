package finance.service;

import finance.model.Config;
import finance.repository.ConfigRepository;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Currency;
import java.util.IllformedLocaleException;
import java.util.List;
import java.util.Locale;

public class ConfigService {
    private static final Config DEFAULT =
            new Config("RUB", "ru-RU", "data.json", "session.json", "reports");
    private final Config config;

    public ConfigService(ConfigRepository repository) {
        if (repository.exists()) {
            config = repository.loadConfig();
            validate(config);
        } else {
            config = DEFAULT;
            repository.saveConfig(config);
        }
    }

    public Config getConfig() {
        return config;
    }

    private static void validate(Config config) {
        if (config == null) {
            throw new FinanceException("Configuration is empty.");
        }
        try {
            Currency.getInstance(required(config.currency(), "currency"));
        } catch (IllegalArgumentException exception) {
            throw new FinanceException("Invalid configuration currency.", exception);
        }
        try {
            Locale locale =
                    new Locale.Builder()
                            .setLanguageTag(required(config.locale(), "locale"))
                            .build();
            if (locale.getLanguage().isEmpty()) {
                throw new FinanceException("Configuration locale must specify a language.");
            }
        } catch (IllformedLocaleException exception) {
            throw new FinanceException("Invalid configuration locale.", exception);
        }

        List<Path> paths =
                List.of(
                        Path.of("config.json"),
                        relativePath(config.dataFile(), "dataFile"),
                        relativePath(config.sessionFile(), "sessionFile"),
                        relativePath(config.reportsDirectory(), "reportsDirectory"));
        for (int i = 0; i < paths.size(); i++) {
            for (int j = i + 1; j < paths.size(); j++) {
                if (paths.get(i).startsWith(paths.get(j))
                        || paths.get(j).startsWith(paths.get(i))) {
                    throw new FinanceException("Configuration storage paths must not overlap.");
                }
            }
        }
    }

    private static Path relativePath(String value, String field) {
        try {
            Path path = Path.of(required(value, field)).normalize();
            if (path.getRoot() != null || path.toString().isEmpty() || path.startsWith("..")) {
                throw new FinanceException(
                        "Configuration " + field + " must stay inside the application directory.");
            }
            return path;
        } catch (InvalidPathException exception) {
            throw new FinanceException("Invalid configuration path: " + field + ".", exception);
        }
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new FinanceException("Missing configuration value: " + field + ".");
        }
        return value;
    }
}
