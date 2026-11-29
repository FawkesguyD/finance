package finance.model;

public record Config(
        String currency,
        String locale,
        String dataFile,
        String sessionFile,
        String reportsDirectory
) {
}
