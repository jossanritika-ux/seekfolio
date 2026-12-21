package design.seekfolio.accounts;

import java.util.UUID;

/** A user's id: the primary key of {@code users}. */
public record UserId(UUID value) {

    public UserId {
        if (value == null) {
            throw new IllegalArgumentException("a user id is required");
        }
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
