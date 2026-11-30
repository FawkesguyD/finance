package finance.repository;

import finance.model.FinanceReport;
import java.io.UncheckedIOException;
import java.nio.file.Path;

public interface ReportRepository {
    /**
     * Exports the report and returns its path. Throws {@link UncheckedIOException} on I/O failure.
     */
    Path exportReport(FinanceReport report);
}
