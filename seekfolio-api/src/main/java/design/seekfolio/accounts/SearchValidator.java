package design.seekfolio.accounts;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import design.seekfolio.accounts.SavedSearch.Filters;
import design.seekfolio.accounts.SavedSearch.NewSearch;

/**
 * A saved search is written by a stranger and later read by the alert run, so it is checked before it is
 * stored, the way {@link StateValidator} checks the rest: the same body limits, only the fields the app
 * knows, short values, no control characters (so no NUL, which PostgreSQL's {@code jsonb} refuses), and a
 * refusal that names the rule by a fixed code and never echoes the content. At most 20 searches per user,
 * 20 entries per list, and at least one filter (a search that says nothing would alert on every job).
 */
final class SearchValidator {

    static final int MAX_SEARCHES = 20;
    static final int MAX_NAME_LENGTH = 100;
    static final int MAX_ENTRIES = 20;
    static final int MAX_ENTRY_LENGTH = 100;
    static final BigDecimal MAX_MIN_PAY = BigDecimal.valueOf(10_000_000);

    static final Set<String> FAMILIES = Set.of("design", "tech", "sales", "marketing");

    private static final Set<String> FREQUENCIES = Set.of("AFTER_CRAWL", "DAILY", "WEEKLY", "OFF");
    private static final Set<String> SEARCH_KEYS = Set.of("name", "filters");
    private static final Set<String> FILTER_KEYS = Set.of("titles", "families", "countries", "regions", "cities", "workMode", "minPay");
    private static final Pattern COUNTRY = Pattern.compile("^[A-Za-z]{2}$");
    private static final Pattern WORK_MODE = Pattern.compile("^(remote|hybrid|on-?site)$", Pattern.CASE_INSENSITIVE);

    private final StateValidator documents = new StateValidator();

    /** Reads a request body, refusing it as soon as it is larger than 64 KB (the rest is never read). */
    byte[] readBody(InputStream in) throws IOException {
        return documents.readBody(in);
    }

    NewSearch newSearch(byte[] body) {
        ObjectNode document = documents.document(body);
        StateValidator.requireOnly(document, SEARCH_KEYS);
        JsonNode name = document.get("name");
        JsonNode filters = document.get("filters");
        if (name == null || !name.isTextual() || filters == null || !filters.isObject()) {
            throw StateValidator.invalid();
        }
        String cleanName = name.textValue().strip();
        if (cleanName.isEmpty() || cleanName.length() > MAX_NAME_LENGTH || hasControlCharacter(cleanName)) {
            throw StateValidator.invalid();
        }
        Filters checked = filters((ObjectNode) filters);
        if (checked.isEmpty()) {
            throw StateValidator.invalid();
        }
        return new NewSearch(cleanName, checked);
    }

    /** The alert frequency a request asks for: one of the settings, or {@code OFF}. */
    String alertFrequency(byte[] body) {
        ObjectNode document = documents.document(body);
        StateValidator.requireOnly(document, Set.of("frequency"));
        JsonNode frequency = document.get("frequency");
        if (frequency == null || !frequency.isTextual() || !FREQUENCIES.contains(frequency.textValue())) {
            throw StateValidator.invalid();
        }
        return frequency.textValue();
    }

    /** The id a search is addressed by; anything that is not a UUID cannot be anyone's search. */
    static Optional<UUID> searchId(String text) {
        if (text == null || text.length() != 36) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(text));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Filters filters(ObjectNode filters) {
        StateValidator.requireOnly(filters, FILTER_KEYS);
        return new Filters(
                strings(filters.get("titles"), false),
                families(filters.get("families")),
                countries(filters.get("countries")),
                strings(filters.get("regions"), false),
                strings(filters.get("cities"), false),
                workMode(filters.get("workMode")),
                minPay(filters.get("minPay")));
    }

    /** A list of short, distinct, non-blank strings; absent or {@code null} is an empty list. */
    private static List<String> strings(JsonNode value, boolean lowerCase) {
        if (value == null || value.isNull()) {
            return List.of();
        }
        if (!value.isArray() || value.size() > MAX_ENTRIES) {
            throw StateValidator.invalid();
        }
        List<String> out = new ArrayList<>();
        for (JsonNode item : value) {
            if (!item.isTextual()) {
                throw StateValidator.invalid();
            }
            String text = item.textValue().strip();
            if (text.isEmpty() || text.length() > MAX_ENTRY_LENGTH || hasControlCharacter(text)) {
                throw StateValidator.invalid();
            }
            String entry = lowerCase ? text.toLowerCase(Locale.ROOT) : text;
            if (out.stream().noneMatch(entry::equalsIgnoreCase)) {
                out.add(entry);
            }
        }
        return out;
    }

    private static List<String> families(JsonNode value) {
        List<String> families = strings(value, true);
        if (!FAMILIES.containsAll(families)) {
            throw StateValidator.invalid();
        }
        return families;
    }

    private static List<String> countries(JsonNode value) {
        List<String> out = new ArrayList<>();
        for (String country : strings(value, false)) {
            if (!COUNTRY.matcher(country).matches()) {
                throw StateValidator.invalid();
            }
            out.add(country.toUpperCase(Locale.ROOT));
        }
        return out;
    }

    private static String workMode(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual() || !WORK_MODE.matcher(value.textValue().strip()).matches()) {
            throw StateValidator.invalid();
        }
        String mode = value.textValue().strip().toLowerCase(Locale.ROOT);
        return mode.equals("on-site") ? "onsite" : mode;
    }

    /** {@code null} for no floor; a floor of zero is no floor. */
    private static BigDecimal minPay(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        // 1e400 reads as a double that is not finite; it has no decimal form.
        if (!value.isNumber() || (value.isFloatingPointNumber() && !Double.isFinite(value.doubleValue()))) {
            throw StateValidator.invalid();
        }
        BigDecimal amount = value.decimalValue();
        if (amount.signum() < 0 || amount.compareTo(MAX_MIN_PAY) > 0) {
            throw StateValidator.invalid();
        }
        if (amount.signum() == 0) {
            return null;
        }
        BigDecimal stripped = amount.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    private static boolean hasControlCharacter(String text) {
        return text.chars().anyMatch(Character::isISOControl);
    }
}
