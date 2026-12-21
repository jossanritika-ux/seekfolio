package design.seekfolio.jobs;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

/** The wire shape of {@code GET /api/jobs/{id}}: one open posting's full text, which the list leaves out. */
@JsonInclude(Include.ALWAYS)
public record JobTextResponse(String id, String text) {
}
