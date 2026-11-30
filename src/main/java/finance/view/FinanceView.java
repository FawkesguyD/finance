package finance.view;

import finance.model.Category;
import finance.model.FinanceReport;
import finance.model.Transaction;
import java.io.IOException;
import java.util.List;

public interface FinanceView {
    default void showScreen(String... path) {}

    default void showInfo(String message) {
        showResult(message);
    }

    void showAuthMenu();

    void showMainMenu();

    void showHelp(boolean signedIn);

    String readCommand() throws IOException;

    String readInput(String prompt) throws IOException;

    char[] readPassword() throws IOException;

    void showCategories(List<Category> categories);

    void showTransactions(List<Transaction> transactions, List<Category> categories);

    void showReport(FinanceReport report);

    void showError(String message);

    void showWarning(String message);

    void showResult(String message);
}
