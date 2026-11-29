package finance.view;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;

public class ConsoleView implements FinanceView {
    private final BufferedReader input;
    private final PrintWriter output;

    public ConsoleView(BufferedReader input, PrintWriter output) {
        this.input = input;
        this.output = output;
    }

    @Override
    public void showAuthMenu() {
        output.println("Authorization");
        output.println("Sign-in and registration are not available yet.");
        output.println("0. Exit");
    }

    @Override
    public void showMainMenu() {
        output.println("Main menu");
        output.println("0. Exit");
    }

    @Override
    public String readCommand() throws IOException {
        return input.readLine();
    }

    @Override
    public void showError(String message) {
        output.println("Error: " + message);
    }
}
