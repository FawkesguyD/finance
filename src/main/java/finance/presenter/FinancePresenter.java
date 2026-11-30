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
import finance.view.FinanceView;

import java.io.EOFException;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

public class FinancePresenter {
    private final FinanceView view;
    private final AuthService auth;
    private final SessionService sessions;
    private final WalletService wallets;
    private final CategoryService categories;
    private final ReportService reports;
    private final TransferService transfers;

    public FinancePresenter(FinanceView view, AuthService auth, SessionService sessions, WalletService wallets,
                            CategoryService categories, ReportService reports, TransferService transfers) {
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
                    if (signedIn) {
                        handleMainCommand(command.strip());
                    } else {
                        handleAuthCommand(command.strip());
                    }
                } catch (EOFException exception) {
                    return;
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
        switch (command) {
            case "1" -> addTransaction(TransactionType.INCOME);
            case "2" -> addTransaction(TransactionType.EXPENSE);
            case "3" -> {
                TransactionType type = switch (read("Category type (1 = income, 2 = expense):").strip()) {
                    case "1" -> TransactionType.INCOME;
                    case "2" -> TransactionType.EXPENSE;
                    default -> throw new FinanceException("Invalid category type.");
                };
                categories.createCategory(read("Category name:"), type);
                view.showResult("Category created.");
            }
            case "4" -> view.showCategories(categories.categories());
            case "5" -> {
                UUID categoryId = chooseCategory(TransactionType.EXPENSE);
                categories.setBudget(categoryId, readAmount("Budget limit:"));
                view.showResult("Budget saved.");
            }
            case "6" -> view.showTransactions(wallets.history(), categories.categories());
            case "7" -> view.showReport(reports.generate());
            case "8" -> {
                List<Category> options = showCategoryOptions(categories.categories());
                List<UUID> ids = Arrays.stream(read("Category numbers, separated by commas:").split(",", -1))
                        .map(choice -> categoryId(options, choice)).toList();
                view.showReport(reports.generateForCategories(ids));
            }
            case "9" -> showOperation("Transfer completed.",
                    transfers.transfer(read("Recipient login:"), readAmount("Amount:")));
            case "10" -> {
                sessions.logout();
                view.showResult("Signed out.");
            }
            case "11" -> view.showResult("Report exported: " + reports.export());
            default -> view.showError("Unknown command.");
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
        List<Category> options = showCategoryOptions(categories.categories().stream()
                .filter(category -> category.type() == type).toList());
        return categoryId(options, read("Category number:"));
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
            throw new FinanceException("Invalid category number: " + choice.strip() + ".", exception);
        }
        throw new FinanceException("Category number is out of range.");
    }

    private BigDecimal readAmount(String prompt) throws IOException {
        String value = read(prompt).strip();
        if (!value.matches("[+-]?[0-9]+(\\.[0-9]+)?")) {
            throw new FinanceException("Enter a decimal amount using a dot as the decimal separator.");
        }
        return new BigDecimal(value);
    }

    private String read(String prompt) throws IOException {
        String input = view.readInput(prompt);
        if (input == null) {
            throw new EOFException();
        }
        return input;
    }

    private void showOperation(String message, List<String> warnings) {
        view.showResult(message);
        warnings.forEach(view::showWarning);
    }
}
