import java.io.Console;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class AccountHashes {
    public static void main(String[] args) {
        Console console = System.console();
        if (console == null) {
            throw new IllegalStateException("Run this command in an interactive pwsh window.");
        }

        char[] admin = readPassword(console, "New website admin password");
        try {
            char[] temporary = readPassword(console, "Temporary student/librarian password");
            try {
                if (Arrays.equals(admin, temporary)) {
                    throw new IllegalArgumentException("Choose different passwords for admin and other accounts.");
                }
                var encoder = new BCryptPasswordEncoder();
                console.printf("SET @admin_hash = '%s';%n", encoder.encode(CharBuffer.wrap(admin)));
                console.printf("SET @temporary_hash = '%s';%n", encoder.encode(CharBuffer.wrap(temporary)));
            } finally {
                Arrays.fill(temporary, '\0');
            }
        } finally {
            Arrays.fill(admin, '\0');
        }
    }

    private static char[] readPassword(Console console, String label) {
        while (true) {
            char[] password = console.readPassword("%s: ", label);
            if (password == null) {
                throw new IllegalStateException("Password input cancelled.");
            }
            var text = CharBuffer.wrap(password);
            if (password.length >= 10 && !text.toString().isBlank()
                    && StandardCharsets.UTF_8.encode(text).remaining() <= 72) {
                return password;
            }
            Arrays.fill(password, '\0');
            console.printf("Use at least 10 characters and at most 72 UTF-8 bytes.%n");
        }
    }
}
