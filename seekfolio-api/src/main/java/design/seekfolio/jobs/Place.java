package design.seekfolio.jobs;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

/**
 * One place a posting is located, for the cascading Country, State/region and City filters.
 *
 * @param country ISO 3166-1 alpha-2, upper case, never {@code null}
 * @param region  the full English name of the state, province or territory ({@code "Washington"}), or
 *                {@code null} when the posting names none and none is known
 * @param city    the city as written, without workplace words ({@code "Remote"}, {@code "Hybrid"}, ...),
 *                or {@code null}
 */
@JsonInclude(Include.ALWAYS)
public record Place(String country, String region, String city) {

    public Place {
        if (country == null || country.isBlank()) {
            throw new IllegalArgumentException("a place has a country");
        }
    }
}
