package design.seekfolio.jobs;

/**
 * The interval a {@link Salary} amount is paid over. {@code UNSPECIFIED} is for a currency
 * with no tuned plausibility rows whose posting names no period: the amounts are shown as
 * stated and no period is claimed.
 */
public enum PayPeriod {
    HOUR, DAY, WEEK, MONTH, YEAR, UNSPECIFIED
}
