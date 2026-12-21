package design.seekfolio.security;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A source scan (ArchUnit sees calls, not the text of a string being built): no JDBC repository
 * assembles SQL from anything but literals. Every statement handed to the JDBC template must be a
 * string literal, a concatenation of literals, or a named constant whose value is one literal; the
 * values travel as bound parameters. {@code SqlInjectionIT} proves the same thing by behaviour.
 */
class SqlConstructionTest {

    /** The packages that hold JDBC repositories. */
    private static final List<Path> PACKAGES = List.of(
            Path.of("src/main/java/design/seekfolio/jobs"),
            Path.of("src/main/java/design/seekfolio/accounts"));

    /** A call on the JDBC template that takes a statement as its first argument. */
    private static final Pattern CALL = Pattern.compile(
            "\\bjdbc(?:\\s*\\.\\s*getJdbcTemplate\\s*\\(\\s*\\))?\\s*\\.\\s*"
                    + "(update|query|queryForObject|queryForList|queryForMap|batchUpdate|execute)\\s*\\(");
    private static final Pattern CONSTANT_NAME = Pattern.compile("[A-Z][A-Z0-9_]*");
    private static final Pattern CONSTANT = Pattern.compile("static\\s+final\\s+String\\s+(\\w+)\\s*=");

    private static List<Path> repositories() throws IOException {
        List<Path> found = new ArrayList<>();
        for (Path directory : PACKAGES) {
            try (Stream<Path> files = Files.list(directory)) {
                files.filter(p -> p.getFileName().toString().startsWith("Jdbc")).sorted().forEach(found::add);
            }
        }
        return found;
    }

    /** Blanks comments and the inside of every string literal and text block, keeping the quotes. */
    private static String blankLiterals(String source) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < source.length()) {
            if (source.startsWith("\"\"\"", i)) {
                int end = source.indexOf("\"\"\"", i + 3);
                out.append("\"\"");
                i = end + 3;
            } else if (source.charAt(i) == '"') {
                int j = i + 1;
                while (source.charAt(j) != '"') {
                    j += source.charAt(j) == '\\' ? 2 : 1;
                }
                out.append("\"\"");
                i = j + 1;
            } else if (source.startsWith("//", i)) {
                i = source.indexOf('\n', i);
            } else if (source.startsWith("/*", i)) {
                i = source.indexOf("*/", i) + 2;
            } else {
                out.append(source.charAt(i++));
            }
        }
        return out.toString();
    }

    /** The text of the first argument of the call whose opening parenthesis ends at {@code from}. */
    private static String firstArgument(String code, int from) {
        int depth = 0;
        for (int i = from; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                if (depth == 0) {
                    return code.substring(from, i);
                }
                depth--;
            } else if (c == ',' && depth == 0) {
                return code.substring(from, i);
            }
        }
        throw new IllegalStateException("unterminated call");
    }

    @Test
    void everyStatementHandedToTheJdbcTemplateIsALiteralOrALiteralConstant() throws IOException {
        List<String> checked = new ArrayList<>();
        List<String> offenders = new ArrayList<>();
        for (Path file : repositories()) {
            String code = blankLiterals(Files.readString(file));
            Matcher call = CALL.matcher(code);
            while (call.find()) {
                String argument = firstArgument(code, call.end()).strip();
                checked.add(file.getFileName() + ": " + call.group(1));
                boolean literalsOnly = argument.matches("(\"\"\\s*\\+?\\s*)+");
                if (!literalsOnly && !CONSTANT_NAME.matcher(argument).matches()) {
                    offenders.add(file.getFileName() + ": " + call.group(1) + "(" + argument + ", ...)");
                }
            }
        }

        assertThat(checked).as("the scan must find the repositories' statements").hasSizeGreaterThanOrEqualTo(25);
        assertThat(offenders).as("statements that are not plain literals or constants").isEmpty();
    }

    @Test
    void theScanCoversTheAccountsRepositoryToo() throws IOException {
        assertThat(repositories()).extracting(p -> p.getFileName().toString())
                .contains("JdbcJobRepository.java", "JdbcUserRepository.java", "JdbcStateRepository.java",
                        "JdbcSearchRepository.java", "JdbcAlertRepository.java", "JdbcAccountLifecycleRepository.java");
    }

    @Test
    void theCredentialCleanupStatementsAreLiteralConstantsWithBoundParameters() throws IOException {
        String code = Files.readString(Path.of("src/main/java/design/seekfolio/accounts/JdbcAccountLifecycleRepository.java"));

        assertThat(code).contains("jdbc.update(PURGE_EXPIRED_SESSIONS,", "jdbc.update(PURGE_SPENT_TOKENS,")
                .contains("expires_at < :now", "expires_at < :cutoff OR used_at < :cutoff");
    }

    @Test
    void everySqlConstantIsOneLiteralWithNothingAppendedToIt() throws IOException {
        List<String> found = new ArrayList<>();
        List<String> offenders = new ArrayList<>();
        for (Path file : repositories()) {
            String code = blankLiterals(Files.readString(file));
            Matcher constant = CONSTANT.matcher(code);
            while (constant.find()) {
                String initializer = code.substring(constant.end(), code.indexOf(';', constant.end())).strip();
                found.add(file.getFileName() + ": " + constant.group(1));
                if (!initializer.matches("(\"\"\\s*\\+?\\s*)+")) {
                    offenders.add(file.getFileName() + ": " + constant.group(1) + " = " + initializer);
                }
            }
        }

        assertThat(found).as("the scan must find the SQL constants").hasSizeGreaterThanOrEqualTo(20);
        assertThat(offenders).isEmpty();
    }

    @Test
    void noRepositoryFormatsOrConcatenatesStatementText() throws IOException {
        for (Path file : repositories()) {
            String code = blankLiterals(Files.readString(file));
            assertThat(code).as(file.getFileName().toString())
                    .doesNotContain("String.format(", ".formatted(", ".concat(", "StringBuilder", "StringBuffer");
        }
    }

    @Test
    void theScanItselfRecognisesAConcatenatedStatement() {
        String code = blankLiterals("jdbc.update(\"DELETE FROM job WHERE id = '\" + id + \"'\", params);");
        Matcher call = CALL.matcher(code);

        assertThat(call.find()).isTrue();
        String argument = firstArgument(code, call.end()).strip();
        assertThat(argument.matches("(\"\"\\s*\\+?\\s*)+")).as("'%s' is not literals only", argument).isFalse();
    }
}
