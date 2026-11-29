package finance.view;

import java.io.IOException;

public interface FinanceView {
    void showAuthMenu();

    void showMainMenu();

    String readCommand() throws IOException;

    void showError(String message);
}
