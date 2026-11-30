package finance.view;

import finance.model.Category;
import finance.model.FinanceReport;
import finance.model.Transaction;
import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

public class ConsoleView implements FinanceView {
    private static final DateTimeFormatter UTC =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
    private final BufferedReader input;
    private final PrintWriter output;
    private final Console console;
    private final String currency;
    private final boolean color;

    public ConsoleView(BufferedReader input, PrintWriter output, Console console, String currency) {
        this.input = input;
        this.output = output;
        this.console = console;
        this.currency = currency;
        String term = System.getenv("TERM");
        color =
                console != null
                        && System.getenv("NO_COLOR") == null
                        && term != null
                        && !term.equals("dumb");
    }

    private String style(String code, String text) {
        return color ? "\033[" + code + "m" + text + "\033[0m" : text;
    }

    @Override
    public void showScreen(String... path) {
        output.println();
        output.println(style("1;36", "Personal Finance") + "  ────────────────────────");
        output.println("  " + style("1", String.join(" / ", path)));
    }

    @Override
    public void showAuthMenu() {
        showScreen("Authorization");
        output.println("  1. Sign in    2. Register");
        navigation();
    }

    @Override
    public void showMainMenu() {
        showScreen("Dashboard", "Main menu");
        String group = "";
        int column = 0;
        for (DashboardAction action : DashboardAction.values()) {
            if (!group.equals(action.group)) {
                if (column != 0) output.println();
                column = 0;
                group = action.group;
                output.println(style("1", "  " + group));
            }
            output.printf("    %2s. %-24s", action.command, action.title);
            column = (column + 1) % 2;
            if (column == 0) output.println();
        }
        if (column != 0) output.println();
        navigation();
    }

    private void navigation() {
        output.println("  help. Examples and navigation    0. Exit");
    }

    @Override
    public void showHelp(boolean signedIn) {
        showScreen(signedIn ? "Dashboard" : "Authorization", "Help");
        showInfo(
                "Enter one answer per line. Use /back at a text prompt (except passwords) to cancel.");
        output.println(
                signedIn
                        ? "Example: 3 -> 2 -> Food creates an expense category. 5 -> 1 -> 1000 sets its budget if it is first.\n"
                                + "2 -> 1 -> 25.50 records an expense. Use 7 for totals or 8 and e.g. 1,2 for a selection.\n"
                                + "13 prints a JSON path; 14 replaces only your current wallet after confirmation."
                        : "Example: choose 2, enter a login and password; then choose 1 and enter the same credentials.");
    }

    @Override
    public String readCommand() throws IOException {
        prompt("Command:");
        return line();
    }

    private String line() throws IOException {
        return console == null ? input.readLine() : console.readLine();
    }

    private void prompt(String label) {
        output.print(style("36", "  › ") + label);
        if (console == null) output.println();
        else output.print(" ");
        output.flush();
    }

    @Override
    public String readInput(String prompt) throws IOException {
        prompt(prompt + "  [/back to cancel]");
        return line();
    }

    @Override
    public char[] readPassword() throws IOException {
        prompt(console == null ? "Password: (input may be visible)" : "Password:");
        if (console != null) return console.readPassword();
        String password = line();
        return password == null ? null : password.toCharArray();
    }

    @Override
    public void showCategories(List<Category> categories) {
        if (categories.isEmpty()) {
            showInfo("No categories. Use 3 to create one.");
        }
        for (int i = 0; i < categories.size(); i++) {
            Category category = categories.get(i);
            output.printf("  %3d. %-7s  %s%n", i + 1, category.type(), category.name());
        }
    }

    @Override
    public void showTransactions(List<Transaction> transactions, List<Category> categories) {
        if (transactions.isEmpty()) {
            showInfo("No transactions.");
            return;
        }
        Map<UUID, String> names =
                categories.stream().collect(Collectors.toMap(Category::id, Category::name));
        String row = "  %-19s  %-7s  %16s  %s%n";
        output.printf(row, "Date (UTC)", "Type", "Amount", "Category");
        for (Transaction transaction : transactions) {
            output.printf(
                    row,
                    UTC.format(transaction.createdAt()),
                    transaction.type(),
                    money(transaction.amount()),
                    names.getOrDefault(transaction.categoryId(), "Unknown category"));
        }
    }

    @Override
    public void showReport(FinanceReport report) {
        output.println(style("1", "  Summary"));
        String row = "    %-10s %16s%n";
        output.printf(row, "Income:", money(report.income()));
        output.printf(row, "Expenses:", money(report.expenses()));
        output.printf(row, "Balance:", money(report.balance()));
        output.println(style("1", "  Category totals"));
        if (report.categoryTotals().isEmpty()) showInfo("No category totals.");
        report.categoryTotals()
                .forEach(
                        t ->
                                output.printf(
                                        "    %16s  %-7s  %s%n",
                                        money(t.total()),
                                        t.category().type(),
                                        t.category().name()));
        output.println(style("1", "  Budgets"));
        if (report.budgets().isEmpty()) showInfo("No budgets set.");
        else {
            String budgetRow = "    %14s  %14s  %14s  %s%n";
            output.printf(budgetRow, "Limit", "Spent", "Remaining", "Category / status");
            report.budgets()
                    .forEach(
                            b -> {
                                String status =
                                        switch (b.remaining().signum()) {
                                            case -1 -> "over limit";
                                            case 0 -> "at limit";
                                            default -> "within limit";
                                        };
                                output.printf(
                                        budgetRow,
                                        money(b.limit()),
                                        money(b.spent()),
                                        money(b.remaining()),
                                        b.category().name() + " / " + status);
                            });
        }
    }

    @Override
    public void showError(String message) {
        notice("31", "ERROR", message);
    }

    @Override
    public void showWarning(String message) {
        notice("33", "WARNING", message);
    }

    @Override
    public void showResult(String message) {
        notice("32", "SUCCESS", message);
    }

    @Override
    public void showInfo(String message) {
        notice("36", "INFO", message);
    }

    private void notice(String colorCode, String label, String message) {
        output.println("  " + style(colorCode, "[" + label + "]") + " " + message);
    }

    private String money(BigDecimal amount) {
        int digits = java.util.Currency.getInstance(currency).getDefaultFractionDigits();
        return amount.setScale(Math.max(amount.scale(), Math.max(0, digits))).toPlainString()
                + " "
                + currency;
    }
}
