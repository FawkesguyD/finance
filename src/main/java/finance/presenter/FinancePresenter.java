package finance.presenter;

import finance.model.Category;
import finance.model.TransactionType;
import finance.service.AuthService;
import finance.service.CategoryService;
import finance.service.FinanceException;
import finance.service.ReportService;
import finance.service.SessionService;
import finance.service.TransferService;
import finance.service.WalletService;
import finance.view.DashboardAction;
import finance.view.FinanceView;
import java.io.EOFException;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

public class FinancePresenter {
    private final FinanceView view;
    private final AuthService auth;
    private final SessionService sessions;
    private final WalletService wallets;
    private final CategoryService categories;
    private final ReportService reports;
    private final TransferService transfers;

    public FinancePresenter(
            FinanceView view,
            AuthService auth,
            SessionService sessions,
            WalletService wallets,
            CategoryService categories,
            ReportService reports,
            TransferService transfers) {
        this.view = view;
        this.auth = auth;
        this.sessions = sessions;
        this.wallets = wallets;
        this.categories = categories;
        this.reports = reports;
        this.transfers = transfers;
    }

    public void run() throws IOException {
        try {
            while (true) {
                boolean signedIn = sessions.isActive();
                if (signedIn) {
                    view.showMainMenu();
                } else {
                    view.showAuthMenu();
                }
                String command = view.readCommand();
                if (command == null || command.strip().equals("0")) {
                    return;
                }
                try {
                    if (command.strip().equalsIgnoreCase("help")) {
                        view.showHelp(signedIn);
                        continue;
                    }
                    if (signedIn) {
                        handleMainCommand(command.strip());
                    } else {
                        handleAuthCommand(command.strip());
                    }
                } catch (EOFException exception) {
                    return;
                } catch (Cancelled exception) {
                    view.showInfo("Operation cancelled; no changes made.");
                } catch (FinanceException exception) {
                    view.showError(exception.getMessage());
                }
            }
        } finally {
            sessions.logout();
        }
    }

    private void handleAuthCommand(String command) throws IOException {
        if (!command.equals("1") && !command.equals("2")) {
            view.showError("Unknown command.");
            return;
        }
        view.showScreen("Authorization", command.equals("1") ? "Sign in" : "Register");
        String login = read("Login:");
        char[] password = view.readPassword();
        if (password == null) {
            throw new EOFException();
        }
        try {
            if (command.equals("1")) {
                sessions.login(login, password);
                view.showResult("Signed in.");
            } else {
                auth.register(login, password);
                view.showResult("Registered. Sign in to continue.");
            }
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private void handleMainCommand(String command) throws IOException {
        var action =
                Arrays.stream(DashboardAction.values())
                        .filter(a -> a.command.equals(command))
                        .findFirst();
        if (action.isEmpty()) {
            view.showError("Unknown command.");
            return;
        }
        var selected = action.get();
        view.showScreen("Dashboard", selected.group, selected.title);
        switch (selected) {
            case INCOME -> addTransaction(TransactionType.INCOME);
            case EXPENSE -> addTransaction(TransactionType.EXPENSE);
            case CREATE -> {
                TransactionType type =
                        readParsed(
                                "Category type (1 = income, 2 = expense):",
                                value ->
                                        switch (value.strip()) {
                                            case "1" -> TransactionType.INCOME;
                                            case "2" -> TransactionType.EXPENSE;
                                            default ->
                                                    throw new FinanceException(
                                                            "Invalid category type.");
                                        });
                categories.createCategory(read("Category name:"), type);
                view.showResult("Category created.");
            }
            case LIST -> view.showCategories(categories.categories());
            case BUDGET -> {
                UUID categoryId = chooseCategory(TransactionType.EXPENSE);
                showOperation(
                        "Budget saved.",
                        categories.setBudget(categoryId, readAmount("Budget limit:")));
            }
            case HISTORY -> view.showTransactions(wallets.history(), categories.categories());
            case REPORT -> view.showReport(reports.generate());
            case FILTER -> {
                List<Category> options = showCategoryOptions(categories.categories());
                List<UUID> ids =
                        readParsed(
                                "Category numbers, separated by commas:",
                                value ->
                                        Arrays.stream(value.split(",", -1))
                                                .map(choice -> categoryId(options, choice))
                                                .toList());
                view.showReport(reports.generateForCategories(ids));
            }
            case TRANSFER ->
                    showOperation(
                            "Transfer completed.",
                            transfers.transfer(read("Recipient login:"), readAmount("Amount:")));
            case SIGN_OUT -> {
                sessions.logout();
                view.showResult("Signed out.");
            }
            case EXPORT_REPORT -> view.showResult("Report exported: " + reports.export());
            case RENAME -> {
                var options = showCategoryOptions(categories.categories());
                UUID id = readParsed("Category number:", value -> categoryId(options, value));
                categories.renameCategory(id, read("New category name:"));
                view.showResult("Category renamed.");
            }
            case EXPORT_WALLET -> view.showResult("Snapshot exported: " + wallets.exportSnapshot());
            case IMPORT -> {
                String path = read("Wallet JSON path:").strip();
                if (read("Replace all categories, budgets and operations in YOUR wallet? Type YES:")
                        .strip()
                        .equals("YES")) {
                    wallets.importSnapshot(path);
                    view.showResult("Wallet imported.");
                } else {
                    view.showInfo("Import cancelled; wallet unchanged.");
                }
            }
        }
    }

    private void addTransaction(TransactionType type) throws IOException {
        UUID categoryId = chooseCategory(type);
        BigDecimal amount = readAmount("Amount:");
        if (type == TransactionType.INCOME) {
            showOperation("Income recorded.", wallets.addIncome(categoryId, amount));
        } else {
            showOperation("Expense recorded.", wallets.addExpense(categoryId, amount));
        }
    }

    private UUID chooseCategory(TransactionType type) throws IOException {
        List<Category> options =
                showCategoryOptions(
                        categories.categories().stream()
                                .filter(category -> category.type() == type)
                                .toList());
        return readParsed("Category number:", value -> categoryId(options, value));
    }

    private List<Category> showCategoryOptions(List<Category> options) {
        if (options.isEmpty()) {
            throw new FinanceException("No matching categories. Create a category first.");
        }
        view.showCategories(options);
        return options;
    }

    private static UUID categoryId(List<Category> options, String choice) {
        try {
            int number = Integer.parseInt(choice.strip());
            if (number > 0 && number <= options.size()) {
                return options.get(number - 1).id();
            }
        } catch (NumberFormatException exception) {
            throw new FinanceException(
                    "Invalid category number: " + choice.strip() + ".", exception);
        }
        throw new FinanceException("Category number is out of range.");
    }

    private BigDecimal readAmount(String prompt) throws IOException {
        return readParsed(prompt, FinancePresenter::parseAmount);
    }

    private static BigDecimal parseAmount(String input) {
        String value = input.strip();
        if (value.length() > 32) {
            throw new FinanceException("Amount is too long (maximum 32 characters).");
        }
        if (!value.matches("[+-]?[0-9]+(\\.[0-9]+)?")) {
            throw new FinanceException(
                    "Enter a decimal amount using a dot as the decimal separator.");
        }
        return new BigDecimal(value);
    }

    private String read(String prompt) throws IOException {
        String input = view.readInput(prompt);
        if (input == null) {
            throw new EOFException();
        }
        if (input.strip().equals("/back")) {
            throw new Cancelled();
        }
        return input;
    }

    private static final class Cancelled extends RuntimeException {}

    private <T> T readParsed(String prompt, Function<String, T> parse) throws IOException {
        while (true) {
            String value = read(prompt);
            try {
                return parse.apply(value);
            } catch (FinanceException exception) {
                view.showError(exception.getMessage());
            }
        }
    }

    private void showOperation(String message, List<String> warnings) {
        view.showResult(message);
        warnings.forEach(view::showWarning);
    }
}
