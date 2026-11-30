package finance.view;

/** Display order follows the menu groups; command numbers remain stable. */
public enum DashboardAction {
    INCOME("1", "Transactions", "Add income"),
    EXPENSE("2", "Transactions", "Add expense"),
    HISTORY("6", "Transactions", "Transaction history"),
    TRANSFER("9", "Transactions", "Transfer"),
    CREATE("3", "Categories", "Create category"),
    LIST("4", "Categories", "List categories"),
    RENAME("12", "Categories", "Rename category"),
    BUDGET("5", "Budgets", "Set budget"),
    REPORT("7", "Statistics", "Financial report"),
    FILTER("8", "Statistics", "Report for selected categories"),
    EXPORT_REPORT("11", "Statistics", "Export full report"),
    EXPORT_WALLET("13", "Wallet", "Export wallet (JSON)"),
    IMPORT("14", "Wallet", "Replace wallet from JSON"),
    SIGN_OUT("10", "Session", "Sign out");

    public final String command;
    public final String group;
    public final String title;

    DashboardAction(String command, String group, String title) {
        this.command = command;
        this.group = group;
        this.title = title;
    }
}
