package finance.repository;

import finance.model.Config;

public interface ConfigRepository {
    Config loadConfig();

    void saveConfig(Config config);

    boolean exists();
}
