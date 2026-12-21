package design.seekfolio.accounts;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * One saved search: a name and the filters an alert email matches new jobs against. Every field of
 * {@link Filters} is optional; a search matches a job that satisfies all the fields it sets. The values
 * were checked by {@link SearchValidator} before they were stored.
 *
 * @param id        the search
 * @param name      what the user called it
 * @param filters   what it looks for
 * @param createdAt when it was saved
 */
record SavedSearch(UUID id, String name, Filters filters, Instant createdAt) {

    /**
     * What a search looks for. A list matches when the job has any of its entries; the fields together
     * must all match.
     *
     * @param titles    words a title contains (case-insensitive), as the Jobs page's title chips
     * @param families  job families ({@code design}, {@code tech}, {@code sales}, {@code marketing})
     * @param countries ISO 3166-1 alpha-2 codes, upper case
     * @param regions   state or region names, as the posting's places spell them (case-insensitive)
     * @param cities    city names (case-insensitive)
     * @param workMode  {@code remote}, {@code hybrid} or {@code onsite}; {@code null} for any
     * @param minPay    the least a stated yearly USD pay may top out at; {@code null} for no floor
     */
    record Filters(List<String> titles, List<String> families, List<String> countries, List<String> regions,
            List<String> cities, String workMode, BigDecimal minPay) {

        Filters {
            titles = titles == null ? List.of() : List.copyOf(titles);
            families = families == null ? List.of() : List.copyOf(families);
            countries = countries == null ? List.of() : List.copyOf(countries);
            regions = regions == null ? List.of() : List.copyOf(regions);
            cities = cities == null ? List.of() : List.copyOf(cities);
        }

        /** Whether the search says nothing at all (it would match every job). */
        boolean isEmpty() {
            return titles.isEmpty() && families.isEmpty() && countries.isEmpty() && regions.isEmpty()
                    && cities.isEmpty() && workMode == null && minPay == null;
        }

        /** The stored and served form: only the fields that are set. */
        ObjectNode toJson() {
            ObjectNode json = JsonNodeFactory.instance.objectNode();
            put(json, "titles", titles);
            put(json, "families", families);
            put(json, "countries", countries);
            put(json, "regions", regions);
            put(json, "cities", cities);
            if (workMode != null) {
                json.put("workMode", workMode);
            }
            if (minPay != null) {
                json.put("minPay", minPay);
            }
            return json;
        }

        /** Reads the stored form back. Anything the validator would not have stored is ignored, never trusted. */
        static Filters fromJson(JsonNode json) {
            return new Filters(strings(json.get("titles")), strings(json.get("families")),
                    strings(json.get("countries")), strings(json.get("regions")), strings(json.get("cities")),
                    json.hasNonNull("workMode") && json.get("workMode").isTextual() ? json.get("workMode").textValue() : null,
                    json.hasNonNull("minPay") && json.get("minPay").isNumber() ? json.get("minPay").decimalValue() : null);
        }

        private static void put(ObjectNode json, String field, List<String> values) {
            if (!values.isEmpty()) {
                values.forEach(json.putArray(field)::add);
            }
        }

        private static List<String> strings(JsonNode array) {
            List<String> out = new ArrayList<>();
            if (array != null && array.isArray()) {
                for (JsonNode item : array) {
                    if (item.isTextual()) {
                        out.add(item.textValue());
                    }
                }
            }
            return out;
        }
    }

    /** What a request to save a search carries, checked. */
    record NewSearch(String name, Filters filters) {
    }
}
