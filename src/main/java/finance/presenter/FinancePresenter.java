package finance.presenter;

import finance.view.FinanceView;

import java.io.IOException;

public class FinancePresenter {
    private final FinanceView view;

    public FinancePresenter(FinanceView view) {
        this.view = view;
    }

    public void run() throws IOException {
        while (true) {
            view.showAuthMenu();
            String command = view.readCommand();
            if (command == null || command.strip().equals("0")) {
                return;
            }

            view.showError("Unknown command.");
        }
    }
}
