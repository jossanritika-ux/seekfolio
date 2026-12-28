package design.seekfolio.accounts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** {@link UserRepository} in memory, with the same rules the SQL has (the IT proves the SQL). */
final class FakeUserRepository implements UserRepository {

    private record Token(String email, byte[] hash, Instant expiresAt, String from, boolean[] used) {
    }

    private record Session(UserId user, Instant[] expiresAt) {
    }

    private final List<Token> tokens = new ArrayList<>();
    private final Map<String, UserId> usersByEmail = new HashMap<>();
    private final Map<UserId, String> emails = new HashMap<>();
    private final Map<String, UserId> identities = new HashMap<>();
    private final Set<UserId> deleted = new HashSet<>();
    private final Map<String, Session> sessions = new HashMap<>();

    @Override
    public boolean insertLoginTokenWithinLimits(UUID id, String email, byte[] tokenHash, Instant expiresAt,
            String requestedFrom, Instant since, int perAddress, int perClient) {
        long byAddress = tokens.stream().filter(t -> t.email.equals(email) && t.expiresAt.isAfter(since)).count();
        long byClient = tokens.stream().filter(t -> t.from.equals(requestedFrom) && t.expiresAt.isAfter(since)).count();
        if (byAddress >= perAddress || byClient >= perClient) {
            return false;
        }
        tokens.add(new Token(email, tokenHash, expiresAt, requestedFrom, new boolean[1]));
        return true;
    }

    @Override
    public Optional<UserId> redeemLoginToken(byte[] tokenHash, Instant now) {
        for (Token token : tokens) {
            if (Arrays.equals(token.hash, tokenHash) && !token.used[0] && token.expiresAt.isAfter(now)) {
                token.used[0] = true;
                return findOrCreateVerifiedUser(token.email, now);
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<String> peekLoginToken(byte[] tokenHash, Instant now) {
        for (Token token : tokens) {
            if (Arrays.equals(token.hash, tokenHash) && !token.used[0] && token.expiresAt.isAfter(now)) {
                return Optional.of(token.email);
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<UserId> findOrCreateVerifiedUser(String email, Instant now) {
        UserId user = usersByEmail.computeIfAbsent(email, e -> {
            UserId created = new UserId(UUID.randomUUID());
            emails.put(created, e);
            return created;
        });
        return deleted.contains(user) ? Optional.empty() : Optional.of(user);
    }

    @Override
    public void insertSession(byte[] idHash, UserId user, Instant now, Instant expiresAt, String userAgent) {
        sessions.put(Arrays.toString(idHash), new Session(user, new Instant[] {expiresAt}));
    }

    @Override
    public Optional<AuthenticatedUser> touchSession(byte[] idHash, Instant now, Instant newExpiry) {
        Session session = sessions.get(Arrays.toString(idHash));
        if (session == null || !session.expiresAt[0].isAfter(now) || deleted.contains(session.user)) {
            return Optional.empty();
        }
        session.expiresAt[0] = newExpiry;
        return Optional.of(new AuthenticatedUser(session.user, emails.get(session.user), "OFF", null));
    }

    @Override
    public void deleteSession(byte[] idHash) {
        sessions.remove(Arrays.toString(idHash));
    }

    @Override
    public void deleteSessionsOf(UserId user) {
        sessions.values().removeIf(s -> s.user.equals(user));
    }

    @Override
    public UserId linkOrCreate(String provider, String subject, String verifiedEmail) {
        UserId user = identities.get(provider + ":" + subject);
        if (user == null) {
            user = findOrCreateVerifiedUser(verifiedEmail, Instant.now()).orElseThrow(() -> new AccountException("account is being deleted"));
            identities.put(provider + ":" + subject, user);
        }
        if (deleted.contains(user)) {
            throw new AccountException("account is being deleted");
        }
        return user;
    }

    void markDeleted(UserId user) {
        deleted.add(user);
    }

    int tokenCount() {
        return tokens.size();
    }
}
