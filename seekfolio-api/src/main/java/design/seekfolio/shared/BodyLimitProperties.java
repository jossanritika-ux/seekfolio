package design.seekfolio.shared;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * {@code seekfolio.api.body.*} in application.yml: how much request body the API reads at all.
 *
 * <p>Every writing endpoint under {@code /api} takes a small JSON document — the largest is the stored
 * state, which {@code accounts.StateValidator} caps at 64 KB of its own accord. The default here is that
 * same 64 KB, so the two agree and the cap can be raised from the environment without a rebuild.
 *
 * @param maxSize the largest body a {@code POST}, {@code PUT} or {@code PATCH} under {@code /api} may
 *                carry; a bigger one is refused with 413 before anything parses it. Zero or less means
 *                "use the default": the cap is not switchable off, because the point of it is that no
 *                request can be made to allocate more than this
 */
@ConfigurationProperties("seekfolio.api.body")
public record BodyLimitProperties(DataSize maxSize) {

    /** The same 64 KB {@code accounts.StateValidator} enforces on a stored document. */
    public static final DataSize DEFAULT_MAX_SIZE = DataSize.ofKilobytes(64);

    public BodyLimitProperties {
        maxSize = maxSize == null || maxSize.toBytes() <= 0 ? DEFAULT_MAX_SIZE : maxSize;
    }
}
