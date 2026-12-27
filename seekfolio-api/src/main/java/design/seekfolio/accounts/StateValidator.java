package design.seekfolio.accounts;

import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import design.seekfolio.shared.JacksonConfig;

/**
 * Every document a user sends to keep (profile, resume, fit rules, an application) is written by a stranger,
 * so it is checked before anything is stored: at most 64 KB, nested at most 8 levels, every string
 * (and field name) short, only the profile fields the app knows, no NUL character (PostgreSQL's
 * {@code jsonb} refuses it). A refusal names the rule by a fixed code and never echoes the content.
 */
final class StateValidator {

    static final int MAX_BODY_BYTES = 64 * 1024;
    static final int MAX_DEPTH = 8;
    static final int MAX_STRING_LENGTH = 2_000;
    static final int MAX_NAME_LENGTH = 100;
    static final int MAX_SAVED_JOBS = 500;
    static final int MAX_APPLICATIONS = 500;
    static final int MAX_SKILLS = 200;
    static final int MAX_TIMELINE_ENTRIES = 200;
    static final int MAX_STATUS_LENGTH = 40;
    static final int MAX_RESUME_LINES = 400;
    static final int MAX_FILE_NAME_LENGTH = 100;

    static final String RESUME_STORAGE = "resume_storage";
    static final Set<String> CONSENT_PURPOSES = Set.of("terms", RESUME_STORAGE);

    static final Set<String> PROFILE_KEYS = Set.of("name", "title", "skills", "years", "email", "site", "location");

    private static final Pattern JOB_ID = Pattern.compile("^[A-Za-z0-9_-]{1,100}$");
    private static final Pattern STATUS = Pattern.compile("^[A-Za-z][A-Za-z _-]{0,39}$");
    private static final Pattern POLICY_VERSION = Pattern.compile("^[A-Za-z0-9._-]{1,32}$");
    private static final Set<String> CONSENT_KEYS = Set.of("policyVersion");
    private static final Set<String> RESUME_KEYS = Set.of("lines", "fileName");
    private static final Set<String> APPLICATION_KEYS_NEW = Set.of("jobId", "status", "timeline");
    private static final Set<String> APPLICATION_KEYS_CHANGE = Set.of("status", "timeline");
    private static final int MAX_FIT_VERSION = 1_000_000;

    /** A refused request: {@code code} is the fixed text in the answer, {@code status} the HTTP status. */
    static final class Rejected extends RuntimeException {

        private final String code;
        private final int status;

        Rejected(String code, int status) {
            super(code, null, false, false);
            this.code = code;
            this.status = status;
        }

        String code() {
            return code;
        }

        int status() {
            return status;
        }
    }

    /** The parts of a new or changed application. {@code timeline} is {@code null} when the request had none. */
    record ApplicationInput(String jobId, String status, ArrayNode timeline) {
    }

    /**
     * The fit rules to store: {@code data} carries {@code version} too. {@code confirmed} is the user's
     * confirmation, kept in its own column and not in {@code data}; {@code null} when the body said nothing.
     */
    record FitRulesInput(int version, ObjectNode data, Boolean confirmed) {
    }

    private final ObjectMapper mapper = JacksonConfig.hardenedMapper();

    /** Reads a request body, refusing it as soon as it is larger than 64 KB (the rest is never read). */
    byte[] readBody(InputStream in) throws IOException {
        byte[] body = in.readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            throw tooLarge();
        }
        return body;
    }

    ObjectNode profile(byte[] body) {
        ObjectNode document = document(body);
        for (Iterator<Map.Entry<String, JsonNode>> fields = document.fields(); fields.hasNext();) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (!PROFILE_KEYS.contains(field.getKey())) {
                throw invalid();
            }
            JsonNode value = field.getValue();
            boolean fits = switch (field.getKey()) {
                case "skills" -> stringArray(value, MAX_SKILLS);
                case "years" -> value.isNumber() || value.isTextual();
                default -> value.isTextual();
            };
            if (!fits) {
                throw invalid();
            }
        }
        return document;
    }

    /** The resume to store: only {@code lines} (1 to 400 strings) and {@code fileName}, both required. */
    ObjectNode resume(byte[] body) {
        ObjectNode document = document(body);
        requireOnly(document, RESUME_KEYS);
        JsonNode lines = document.get("lines");
        JsonNode fileName = document.get("fileName");
        if (lines == null || !stringArray(lines, MAX_RESUME_LINES) || lines.isEmpty()
                || fileName == null || !fileName.isTextual() || fileName.textValue().length() > MAX_FILE_NAME_LENGTH) {
            throw invalid();
        }
        return document;
    }

    /** A consent purpose from the path; anything but a known one is refused. */
    String consentPurpose(String candidate) {
        if (candidate == null || !CONSENT_PURPOSES.contains(candidate)) {
            throw invalid();
        }
        return candidate;
    }

    /** The policy version a consent was given for: only {@code policyVersion}, 1 to 32 letters, digits, dots, dashes. */
    String policyVersion(byte[] body) {
        ObjectNode document = document(body);
        requireOnly(document, CONSENT_KEYS);
        JsonNode version = document.get("policyVersion");
        if (version == null || !version.isTextual() || !POLICY_VERSION.matcher(version.textValue()).matches()) {
            throw invalid();
        }
        return version.textValue();
    }

    FitRulesInput fitRules(byte[] body) {
        ObjectNode document = document(body);
        JsonNode version = document.get("version");
        int number = 1;
        if (version != null) {
            if (!version.isInt() || version.intValue() < 1 || version.intValue() > MAX_FIT_VERSION) {
                throw invalid();
            }
            number = version.intValue();
        }
        document.put("version", number);
        JsonNode confirmed = document.remove("confirmed");
        if (confirmed != null && !confirmed.isBoolean()) {
            throw invalid();
        }
        return new FitRulesInput(number, document, confirmed == null ? null : confirmed.booleanValue());
    }

    ApplicationInput newApplication(byte[] body) {
        ObjectNode document = document(body);
        requireOnly(document, APPLICATION_KEYS_NEW);
        JsonNode jobId = document.get("jobId");
        if (jobId == null || !jobId.isTextual() || !JOB_ID.matcher(jobId.textValue()).matches()) {
            throw invalid();
        }
        return new ApplicationInput(jobId.textValue(), status(document), timeline(document));
    }

    ApplicationInput changedApplication(byte[] body) {
        ObjectNode document = document(body);
        requireOnly(document, APPLICATION_KEYS_CHANGE);
        return new ApplicationInput(null, status(document), timeline(document));
    }

    /** A job id as the jobs API spells it; anything else cannot be a job a user saved. */
    String jobId(String candidate) {
        if (!isJobId(candidate)) {
            throw invalid();
        }
        return candidate;
    }

    static boolean isJobId(String candidate) {
        return candidate != null && JOB_ID.matcher(candidate).matches();
    }

    /** Saving one more job when {@code current} are saved. */
    void checkRoomForSavedJob(int current) {
        if (current >= MAX_SAVED_JOBS) {
            throw new Rejected("limit_reached", 409);
        }
    }

    /** Adding one more application when {@code current} exist. */
    void checkRoomForApplication(int current) {
        if (current >= MAX_APPLICATIONS) {
            throw new Rejected("limit_reached", 409);
        }
    }

    private static String status(ObjectNode document) {
        JsonNode status = document.get("status");
        if (status == null || !status.isTextual() || !STATUS.matcher(status.textValue()).matches()) {
            throw invalid();
        }
        return status.textValue();
    }

    private static ArrayNode timeline(ObjectNode document) {
        JsonNode timeline = document.get("timeline");
        if (timeline == null) {
            return null;
        }
        if (!timeline.isArray() || timeline.size() > MAX_TIMELINE_ENTRIES) {
            throw invalid();
        }
        return (ArrayNode) timeline;
    }

    static void requireOnly(ObjectNode document, Set<String> allowed) {
        for (Iterator<String> names = document.fieldNames(); names.hasNext();) {
            if (!allowed.contains(names.next())) {
                throw invalid();
            }
        }
    }

    private static boolean stringArray(JsonNode value, int max) {
        if (!value.isArray() || value.size() > max) {
            return false;
        }
        for (JsonNode item : value) {
            if (!item.isTextual()) {
                return false;
            }
        }
        return true;
    }

    /** Parses a body into one JSON object and applies the limits that hold for every document. */
    ObjectNode document(byte[] body) {
        if (body.length > MAX_BODY_BYTES) {
            throw tooLarge();
        }
        JsonNode root;
        try {
            // The mapper's own nesting limit (100) stops a hostile body before the stack matters.
            root = mapper.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(body);
        } catch (JsonProcessingException e) {
            throw invalid();
        } catch (IOException e) {
            throw invalid();
        }
        if (root == null || !root.isObject()) {
            throw invalid();
        }
        check(root, 1);
        return (ObjectNode) root;
    }

    private static void check(JsonNode node, int depth) {
        if (node.isTextual()) {
            text(node.textValue(), MAX_STRING_LENGTH);
        } else if (node.isContainerNode() && depth > MAX_DEPTH) {
            throw invalid();
        } else if (node.isObject()) {
            for (Iterator<Map.Entry<String, JsonNode>> fields = node.fields(); fields.hasNext();) {
                Map.Entry<String, JsonNode> field = fields.next();
                text(field.getKey(), MAX_NAME_LENGTH);
                check(field.getValue(), depth + 1);
            }
        } else if (node.isArray()) {
            for (JsonNode item : node) {
                check(item, depth + 1);
            }
        }
    }

    private static void text(String value, int max) {
        if (value.length() > max || value.indexOf('\u0000') >= 0) {
            throw invalid();
        }
    }

    static Rejected invalid() {
        return new Rejected("invalid", 400);
    }

    private static Rejected tooLarge() {
        return new Rejected("too_large", 413);
    }
}
