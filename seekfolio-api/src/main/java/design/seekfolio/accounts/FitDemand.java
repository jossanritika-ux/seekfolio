package design.seekfolio.accounts;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import design.seekfolio.shared.CrawlRequests.Demand;
import design.seekfolio.shared.EmergencyFetch.Place;

/**
 * What a user's saved fit rules ask for: the titles they ticked and the place they chose. The saved shape
 * is the app's own ({@code titles}: a map of title to ticked, {@code country} as a code, {@code region}
 * and {@code city} as names, empty meaning all); anything else is an {@link UnreadableFitRulesException}.
 * Level, experience, salary and the other rules are left out on purpose: changing them changes no demand.
 */
final class FitDemand {

    private FitDemand() {
    }

    static Demand from(JsonNode rules) {
        if (rules == null || !rules.isObject()) {
            throw new UnreadableFitRulesException();
        }
        JsonNode titles = rules.get("titles");
        if (titles == null || !titles.isObject()) {
            throw new UnreadableFitRulesException();
        }
        Set<String> wanted = new LinkedHashSet<>();
        for (Map.Entry<String, JsonNode> title : titles.properties()) {
            if (!title.getValue().isBoolean()) {
                throw new UnreadableFitRulesException();
            }
            if (title.getValue().booleanValue() && !title.getKey().isBlank()) {
                wanted.add(title.getKey().strip());
            }
        }
        String country = text(rules, "country").toUpperCase(java.util.Locale.ROOT);
        String region = text(rules, "region");
        String city = text(rules, "city");
        List<Place> places = country.isEmpty() ? List.of()
                : List.of(new Place(country, region.isEmpty() ? null : region, city.isEmpty() ? null : city));
        return new Demand(wanted, places);
    }

    private static String text(JsonNode rules, String field) {
        JsonNode value = rules.get(field);
        if (value == null || value.isNull()) {
            return "";
        }
        if (!value.isTextual()) {
            throw new UnreadableFitRulesException();
        }
        return value.textValue().strip();
    }
}
