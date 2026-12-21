package design.seekfolio.accounts;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import design.seekfolio.accounts.Mailer.MailMessage;
import design.seekfolio.jobs.Job;
import org.springframework.stereotype.Component;

/**
 * Writes the alert email: plain text, one list of the new jobs, how many more there were, and the
 * one-click unsubscribe the mail also carries in {@code List-Unsubscribe} and
 * {@code List-Unsubscribe-Post: List-Unsubscribe=One-Click} (RFC 8058), which mail clients show as their own
 * "unsubscribe" button. Text that came from a posting is flattened to one line and cut short: it is
 * somebody else's text in our mail. Not web-only: the crawl process sends the alerts.
 */
@Component
class AlertComposer {

    static final String UNSUBSCRIBE_PATH = "/api/alerts/unsubscribe?token=";

    private static final int MAX_FIELD_LENGTH = 150;

    private final AccountsProperties properties;
    private final UnsubscribeTokens tokens;

    AlertComposer(AccountsProperties properties, UnsubscribeTokens tokens) {
        this.properties = properties;
        this.tokens = tokens;
    }

    /**
     * @param to    the recipient's address
     * @param user  the recipient (their unsubscribe token names them)
     * @param jobs  the jobs to list, newest first
     * @param more  how many matching jobs were left off the list
     */
    MailMessage compose(String to, UserId user, List<Job> jobs, int more) {
        String site = properties.publicBaseUrl();
        String unsubscribe = site + UNSUBSCRIBE_PATH + tokens.issue(user);
        int total = jobs.size() + more;

        StringBuilder body = new StringBuilder();
        body.append(total == 1 ? "1 new job matches" : total + " new jobs match").append(" your saved searches on SeekFolio.\n\n");
        int number = 1;
        for (Job job : jobs) {
            body.append(number++).append(". ").append(line(job.title()));
            if (job.company() != null && !job.company().isBlank()) {
                body.append(" - ").append(line(job.company()));
            }
            body.append('\n');
            if (job.location() != null && !job.location().isBlank()) {
                body.append("   ").append(line(job.location())).append('\n');
            }
            if (job.url() != null && job.url().startsWith("https://")) {
                body.append("   ").append(line(job.url())).append('\n');
            }
            body.append('\n');
        }
        if (more > 0) {
            body.append("and ").append(more).append(" more. See them all: ").append(site).append("\n\n");
        }
        body.append("You get this because you saved a search on SeekFolio. To stop these emails: ")
                .append(unsubscribe).append('\n');

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("List-Unsubscribe", "<" + unsubscribe + ">");
        headers.put("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
        String subject = total == 1 ? "SeekFolio: 1 new job matches your searches"
                : "SeekFolio: " + total + " new jobs match your searches";
        return new MailMessage(to, subject, body.toString(), headers);
    }

    /** One line of at most 150 characters: control characters (line breaks included) become spaces. */
    private static String line(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        text.strip().codePoints().limit(MAX_FIELD_LENGTH)
                .forEach(c -> out.appendCodePoint(Character.isISOControl(c) ? ' ' : c));
        return out.toString();
    }
}
