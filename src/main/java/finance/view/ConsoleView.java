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
        output.println("help. Examples and navigation");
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
        output.println("12. Rename category");
        output.println("13. Export wallet (JSON)");
        output.println("14. Replace wallet from JSON");
        output.println("help. Examples and navigation");
        output.println("0. Exit");
    }

    @Override
    public void showHelp(boolean signedIn) {
        output.println("Enter one answer per line. Use /back at a text prompt (except passwords) to cancel.");
        output.println(signedIn
                ? "Example: 3 -> 2 -> Food creates an expense category. 5 -> 1 -> 1000 sets its budget if it is first.\n"
                  + "2 -> 1 -> 25.50 records an expense. Use 7 for totals or 8 and e.g. 1,2 for a selection.\n"
                  + "13 prints a JSON path; 14 replaces only your current wallet after confirmation."
                : "Example: choose 2, enter a login and password; then choose 1 and enter the same credentials.");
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
            output.printf("%-30s %-7s %-20s %16s%n", transaction.createdAt(), transaction.type(),
                    names.get(transaction.categoryId()), money(transaction.amount()));
        }
    }

    @Override
    public void showReport(FinanceReport report) {
        output.println("Income: " + money(report.income()));
        output.println("Expenses: " + money(report.expenses()));
        output.println("Balance: " + money(report.balance()));
        report.categoryTotals().forEach(total -> output.printf("%-28s %16s%n", total.category().name() + " ("
                + total.category().type() + ")", money(total.total())));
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
        int digits = java.util.Currency.getInstance(currency).getDefaultFractionDigits();
        return amount.setScale(Math.max(amount.scale(), Math.max(0, digits))).toPlainString() + " " + currency;
    }
}
