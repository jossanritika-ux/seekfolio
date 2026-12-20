package design.seekfolio.ingest;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code seekfolio.ingest.*} in application.yml. */
@ConfigurationProperties("seekfolio.ingest")
public record IngestProperties(List<Board> boards) {

    public IngestProperties {
        boards = boards == null ? List.of() : List.copyOf(boards);
    }
}
