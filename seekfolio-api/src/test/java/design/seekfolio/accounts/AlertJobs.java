package design.seekfolio.accounts;

import java.time.Instant;
import java.util.List;

import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Place;
import design.seekfolio.jobs.PostedPrecision;
import design.seekfolio.jobs.Salary;

/** Builds the jobs the alert tests need: only what a test sets differs from a plain Seattle design posting. */
final class AlertJobs {

    private String id = "gh-acme-1";
    private String company = "Acme";
    private String title = "Product Designer";
    private String location = "Seattle, Washington, United States";
    private String workplace = "on-site";
    private String country = "US";
    private List<String> countries = List.of("US");
    private List<Place> places = List.of(new Place("US", "Washington", "Seattle"));
    private Salary salary;
    private String url = "https://example.com/jobs/1";
    private Instant firstSeenAt = Instant.parse("2026-12-20T09:00:00Z");

    static AlertJobs job() {
        return new AlertJobs();
    }

    AlertJobs id(String id) {
        this.id = id;
        return this;
    }

    AlertJobs company(String company) {
        this.company = company;
        return this;
    }

    AlertJobs title(String title) {
        this.title = title;
        return this;
    }

    AlertJobs location(String location) {
        this.location = location;
        return this;
    }

    AlertJobs workplace(String workplace) {
        this.workplace = workplace;
        return this;
    }

    AlertJobs places(String country, Place... places) {
        this.country = country;
        this.countries = country == null ? List.of() : List.of(country);
        this.places = List.of(places);
        return this;
    }

    AlertJobs countries(List<String> countries, Place... places) {
        this.country = null;
        this.countries = countries;
        this.places = List.of(places);
        return this;
    }

    AlertJobs salary(long min, long max, String currency, PayPeriod period) {
        this.salary = Salary.of(min, max, currency, period);
        return this;
    }

    AlertJobs url(String url) {
        this.url = url;
        return this;
    }

    AlertJobs firstSeenAt(Instant firstSeenAt) {
        this.firstSeenAt = firstSeenAt;
        return this;
    }

    Job build() {
        String token = id.contains("-") ? id.substring(id.indexOf('-') + 1, id.lastIndexOf('-')) : "acme";
        return Job.of(id, "greenhouse:" + token, id.substring(id.lastIndexOf('-') + 1), company, title, location,
                workplace, false, country, countries, places, firstSeenAt.minusSeconds(3600), PostedPrecision.TIMESTAMP,
                url, "desc", salary, null, firstSeenAt, firstSeenAt, null);
    }
}
