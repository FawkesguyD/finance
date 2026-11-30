package finance.view;

import finance.model.Category;
import finance.model.FinanceReport;
import finance.model.Transaction;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

public class ConsoleView implements FinanceView {
    private final BufferedReader input;
    private final PrintWriter output;
    private final Console console;
    private final String currency;

    public ConsoleView(BufferedReader input, PrintWriter output, Console console, String currency) {
        this.input = input;
        this.output = output;
        this.console = console;
        this.currency = currency;
    }

    @Override
    public void showAuthMenu() {
        output.println("Authorization");
        output.println("1. Sign in");
        output.println("2. Register");
        output.println("0. Exit");
    }

    @Override
    public void showMainMenu() {
        output.println("Main menu");
        output.println("1. Add income");
        output.println("2. Add expense");
        output.println("3. Create category");
        output.println("4. List categories");
        output.println("5. Set budget");
        output.println("6. Transaction history");
        output.println("7. Financial report");
        output.println("8. Report for selected categories");
        output.println("9. Transfer");
        output.println("10. Sign out");
        output.println("11. Export full report");
        output.println("0. Exit");
    }

    @Override
    public String readCommand() throws IOException {
        return console == null ? input.readLine() : console.readLine();
    }

    @Override
    public String readInput(String prompt) throws IOException {
        output.println(prompt);
        return readCommand();
    }

    @Override
    public char[] readPassword() throws IOException {
        if (console != null) {
            return console.readPassword("Password: ");
        }
        String password = readInput("Password:");
        return password == null ? null : password.toCharArray();
    }

    @Override
    public void showCategories(List<Category> categories) {
        if (categories.isEmpty()) {
            output.println("No categories.");
        }
        for (int i = 0; i < categories.size(); i++) {
            Category category = categories.get(i);
            output.println((i + 1) + ". " + category.name() + " (" + category.type() + ")");
        }
    }

    @Override
    public void showTransactions(List<Transaction> transactions, List<Category> categories) {
        if (transactions.isEmpty()) {
            output.println("No transactions.");
            return;
        }
        Map<UUID, String> names = categories.stream().collect(Collectors.toMap(Category::id, Category::name));
        for (Transaction transaction : transactions) {
            output.println(transaction.createdAt() + " " + transaction.type() + " " + names.get(transaction.categoryId())
                    + ": " + money(transaction.amount()));
        }
    }

    @Override
    public void showReport(FinanceReport report) {
        output.println("Income: " + money(report.income()));
        output.println("Expenses: " + money(report.expenses()));
        output.println("Balance: " + money(report.balance()));
        report.categoryTotals().forEach(total -> output.println(total.category().name() + " ("
                + total.category().type() + "): " + money(total.total())));
        report.budgets().forEach(budget -> output.println("Budget for " + budget.category().name() + ": limit "
                + money(budget.limit()) + ", spent " + money(budget.spent()) + ", remaining " + money(budget.remaining())));
    }

    @Override
    public void showError(String message) {
        output.println("Error: " + message);
    }

    @Override
    public void showWarning(String message) {
        output.println("Warning: " + message);
    }

    @Override
    public void showResult(String message) {
        output.println(message);
    }

    private String money(BigDecimal amount) {
        return amount.toPlainString() + " " + currency;
    }
}
