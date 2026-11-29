package finance;

import finance.presenter.FinancePresenter;
import finance.view.ConsoleView;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;

public class Main {
    public static void main(String[] args) {
        try (BufferedReader input = new BufferedReader(new InputStreamReader(System.in))) {
            ConsoleView view = new ConsoleView(input, new PrintWriter(System.out, true));
            new FinancePresenter(view).run();
        } catch (IOException exception) {
            System.err.println("Console I/O error: " + exception.getMessage());
        }
    }
}
