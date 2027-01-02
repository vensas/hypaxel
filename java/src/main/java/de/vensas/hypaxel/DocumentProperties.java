package de.vensas.hypaxel;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The core, extended and custom document properties of a workbook: title, author, company and the
 * other fields that file managers, SharePoint and search show. Immutable; create instances with
 * {@link #builder()}.
 *
 * <p>Set them with {@link XlsxWriter#setProperties(DocumentProperties)}; read them with
 * {@link XlsxReader#properties()}. Fields left unset (null) are not written, and a workbook without
 * properties gets no properties parts at all, so its output does not change. Dates are only
 * written when set: the writer never stamps the current time, so the same properties give the same
 * file.
 *
 * <pre>{@code
 * writer.setProperties(DocumentProperties.builder()
 *         .title("Orders 2024")
 *         .author("Finance")
 *         .company("Example GmbH")
 *         .created(Instant.parse("2024-05-01T12:00:00Z"))
 *         .custom("Classification", "Internal")
 *         .custom("Revision", 3)
 *         .build());
 * }</pre>
 *
 * <p>Custom property values are a {@link String}, a {@link Double} (written as {@code vt:r8};
 * integer types in files are read as numbers too), a {@link Boolean} or an {@link Instant}. Dates
 * are UTC and hold whole seconds in the years 1 to 9999.
 */
public final class DocumentProperties {
    /** No properties. */
    public static final DocumentProperties EMPTY = builder().build();

    /** Longest custom property name Excel accepts. */
    private static final int MAX_NAME_CHARS = 255;
    /** Seconds from 1970-01-01 to 0001-01-01 and to 10000-01-01. */
    private static final long MIN_EPOCH_SECOND = -62_135_596_800L;
    private static final long MAX_EPOCH_SECOND = 253_402_300_800L;

    private final String title;
    private final String subject;
    private final String author;
    private final String keywords;
    private final String description;
    private final String category;
    private final String status;
    private final String lastModifiedBy;
    private final Instant created;
    private final Instant modified;
    private final String company;
    private final String manager;
    private final String application;
    private final Map<String, Object> custom;

    private DocumentProperties(Builder builder) {
        title = builder.title;
        subject = builder.subject;
        author = builder.author;
        keywords = builder.keywords;
        description = builder.description;
        category = builder.category;
        status = builder.status;
        lastModifiedBy = builder.lastModifiedBy;
        created = builder.created;
        modified = builder.modified;
        company = builder.company;
        manager = builder.manager;
        application = builder.application;
        custom = Collections.unmodifiableMap(new LinkedHashMap<>(builder.custom));
    }

    /** Returns a builder with nothing set. */
    public static Builder builder() {
        return new Builder();
    }

    /** Returns a builder that starts from these properties. */
    public Builder toBuilder() {
        Builder builder = new Builder();
        builder.title = title;
        builder.subject = subject;
        builder.author = author;
        builder.keywords = keywords;
        builder.description = description;
        builder.category = category;
        builder.status = status;
        builder.lastModifiedBy = lastModifiedBy;
        builder.created = created;
        builder.modified = modified;
        builder.company = company;
        builder.manager = manager;
        builder.application = application;
        builder.custom.putAll(custom);
        return builder;
    }

    /** Returns the title ({@code dc:title}), or null. */
    public String title() {
        return title;
    }

    /** Returns the subject ({@code dc:subject}), or null. */
    public String subject() {
        return subject;
    }

    /** Returns the author ({@code dc:creator}), or null. */
    public String author() {
        return author;
    }

    /** Returns the keywords ({@code cp:keywords}), or null. */
    public String keywords() {
        return keywords;
    }

    /** Returns the description ({@code dc:description}), shown as comments, or null. */
    public String description() {
        return description;
    }

    /** Returns the category ({@code cp:category}), or null. */
    public String category() {
        return category;
    }

    /** Returns the content status ({@code cp:contentStatus}), such as "Draft", or null. */
    public String status() {
        return status;
    }

    /** Returns who saved the workbook last ({@code cp:lastModifiedBy}), or null. */
    public String lastModifiedBy() {
        return lastModifiedBy;
    }

    /** Returns when the workbook was created ({@code dcterms:created}), or null. */
    public Instant created() {
        return created;
    }

    /** Returns when the workbook was last modified ({@code dcterms:modified}), or null. */
    public Instant modified() {
        return modified;
    }

    /** Returns the extended property {@code Company}, or null. */
    public String company() {
        return company;
    }

    /** Returns the extended property {@code Manager}, or null. */
    public String manager() {
        return manager;
    }

    /** Returns the extended property {@code Application}, or null. */
    public String application() {
        return application;
    }

    /**
     * Returns the custom properties in file order, as an unmodifiable map from name to a
     * {@link String}, {@link Double}, {@link Boolean} or {@link Instant}. Names are unique, ignoring
     * case; look one up ignoring case with {@link #custom(String)}.
     */
    public Map<String, Object> custom() {
        return custom;
    }

    /** Returns the value of the custom property with this name, ignoring case, or null. */
    public Object custom(String name) {
        Objects.requireNonNull(name, "name");
        Object value = custom.get(name);
        if (value != null) {
            return value;
        }
        String key = name.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, Object> entry : custom.entrySet()) {
            if (entry.getKey().toLowerCase(Locale.ROOT).equals(key)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** Returns true if nothing is set. */
    public boolean isEmpty() {
        return !hasCore() && !hasExtended() && custom.isEmpty();
    }

    /** Returns true if a core property ({@code docProps/core.xml}) is set. */
    boolean hasCore() {
        return title != null || subject != null || author != null || keywords != null || description != null
                || category != null || status != null || lastModifiedBy != null || created != null || modified != null;
    }

    /** Returns true if an extended property ({@code docProps/app.xml}) is set. */
    boolean hasExtended() {
        return company != null || manager != null || application != null;
    }

    /**
     * Checks what the writer cannot store: text with characters XML 1.0 cannot hold, custom
     * property names that are empty, longer than 255 characters or repeated (ignoring case),
     * numbers that are not finite and dates outside the years 1 to 9999.
     */
    void validate() {
        for (String text : new String[] {title, subject, author, keywords, description, category, status, lastModifiedBy,
                company, manager, application}) {
            checkText(text);
        }
        checkDate(created);
        checkDate(modified);
        Set<String> seen = new HashSet<>();
        for (Map.Entry<String, Object> entry : custom.entrySet()) {
            String name = entry.getKey();
            if (name.isEmpty() || name.codePointCount(0, name.length()) > MAX_NAME_CHARS) {
                throw invalid("a custom property name must have 1 to 255 characters");
            }
            checkText(name);
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                throw invalid("custom property names must be unique, ignoring case");
            }
            Object value = entry.getValue();
            if (value instanceof String text) {
                checkText(text);
            } else if (value instanceof Double number && !Double.isFinite(number)) {
                throw invalid("a custom property number must be finite");
            } else if (value instanceof Instant date) {
                checkDate(date);
            }
        }
    }

    private static void checkText(String text) {
        if (text == null) {
            return;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean valid = c == '\t' || c == '\n' || c == '\r' || (c >= ' ' && c != '\uFFFE' && c != '\uFFFF');
            if (!valid) {
                throw invalid("document property text contains a control character that XML cannot hold");
            }
        }
    }

    private static void checkDate(Instant date) {
        if (date != null && (date.getEpochSecond() < MIN_EPOCH_SECOND || date.getEpochSecond() >= MAX_EPOCH_SECOND)) {
            throw invalid("a property date must lie in the years 1 to 9999");
        }
    }

    private static XlsxException invalid(String message) {
        return new XlsxException(XlsxException.Kind.INVALID_ARGUMENT, message);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof DocumentProperties p
                && Objects.equals(title, p.title)
                && Objects.equals(subject, p.subject)
                && Objects.equals(author, p.author)
                && Objects.equals(keywords, p.keywords)
                && Objects.equals(description, p.description)
                && Objects.equals(category, p.category)
                && Objects.equals(status, p.status)
                && Objects.equals(lastModifiedBy, p.lastModifiedBy)
                && Objects.equals(created, p.created)
                && Objects.equals(modified, p.modified)
                && Objects.equals(company, p.company)
                && Objects.equals(manager, p.manager)
                && Objects.equals(application, p.application)
                && new ArrayList<>(custom.entrySet()).equals(new ArrayList<>(p.custom.entrySet()));
    }

    @Override
    public int hashCode() {
        return Objects.hash(title, subject, author, keywords, description, category, status, lastModifiedBy, created, modified,
                company, manager, application, custom);
    }

    /** Returns the properties that are set, e.g. {@code DocumentProperties[title=Orders, custom={Revision=3.0}]}. */
    @Override
    public String toString() {
        StringBuilder out = new StringBuilder("DocumentProperties[");
        int start = out.length();
        Object[] fields = {"title", title, "subject", subject, "author", author, "keywords", keywords, "description", description,
            "category", category, "status", status, "lastModifiedBy", lastModifiedBy, "created", created, "modified", modified,
            "company", company, "manager", manager, "application", application};
        for (int i = 0; i < fields.length; i += 2) {
            if (fields[i + 1] != null) {
                out.append(out.length() > start ? ", " : "").append(fields[i]).append('=').append(fields[i + 1]);
            }
        }
        if (!custom.isEmpty()) {
            out.append(out.length() > start ? ", " : "").append("custom=").append(custom);
        }
        return out.append(']').toString();
    }

    /**
     * Builds {@link DocumentProperties}. A text or date setter given null clears the field. The
     * values are validated when the properties are passed to
     * {@link XlsxWriter#setProperties(DocumentProperties)}.
     */
    public static final class Builder {
        private String title;
        private String subject;
        private String author;
        private String keywords;
        private String description;
        private String category;
        private String status;
        private String lastModifiedBy;
        private Instant created;
        private Instant modified;
        private String company;
        private String manager;
        private String application;
        private final Map<String, Object> custom = new LinkedHashMap<>();

        private Builder() {
        }

        /** Sets the title ({@code dc:title}). */
        public Builder title(String value) {
            title = value;
            return this;
        }

        /** Sets the subject ({@code dc:subject}). */
        public Builder subject(String value) {
            subject = value;
            return this;
        }

        /** Sets the author ({@code dc:creator}). */
        public Builder author(String value) {
            author = value;
            return this;
        }

        /** Sets the keywords ({@code cp:keywords}). */
        public Builder keywords(String value) {
            keywords = value;
            return this;
        }

        /** Sets the description ({@code dc:description}), shown as comments. */
        public Builder description(String value) {
            description = value;
            return this;
        }

        /** Sets the category ({@code cp:category}). */
        public Builder category(String value) {
            category = value;
            return this;
        }

        /** Sets the content status ({@code cp:contentStatus}), such as "Draft" or "Final". */
        public Builder status(String value) {
            status = value;
            return this;
        }

        /** Sets who saved the workbook last ({@code cp:lastModifiedBy}). */
        public Builder lastModifiedBy(String value) {
            lastModifiedBy = value;
            return this;
        }

        /** Sets when the workbook was created ({@code dcterms:created}). Fractions of a second are dropped. */
        public Builder created(Instant value) {
            created = truncate(value);
            return this;
        }

        /** Sets when the workbook was last modified ({@code dcterms:modified}). Fractions of a second are dropped. */
        public Builder modified(Instant value) {
            modified = truncate(value);
            return this;
        }

        /** Sets the extended property {@code Company}. */
        public Builder company(String value) {
            company = value;
            return this;
        }

        /** Sets the extended property {@code Manager}. */
        public Builder manager(String value) {
            manager = value;
            return this;
        }

        /** Sets the extended property {@code Application}, the program that wrote the workbook. */
        public Builder application(String value) {
            application = value;
            return this;
        }

        /** Adds a text custom property, or replaces the value of the one with this name (ignoring case). */
        public Builder custom(String name, String value) {
            return put(name, Objects.requireNonNull(value, "value"));
        }

        /** Adds a number custom property ({@code vt:r8}), or replaces the value of the one with this name (ignoring case). */
        public Builder custom(String name, double value) {
            return put(name, value);
        }

        /** Adds a boolean custom property, or replaces the value of the one with this name (ignoring case). */
        public Builder custom(String name, boolean value) {
            return put(name, value);
        }

        /**
         * Adds a date custom property ({@code vt:filetime}), or replaces the value of the one with
         * this name (ignoring case). Fractions of a second are dropped.
         */
        public Builder custom(String name, Instant value) {
            return put(name, truncate(Objects.requireNonNull(value, "value")));
        }

        /** Removes the custom property with this name (ignoring case), if there is one. */
        public Builder removeCustom(String name) {
            String existing = find(Objects.requireNonNull(name, "name"));
            if (existing != null) {
                custom.remove(existing);
            }
            return this;
        }

        private Builder put(String name, Object value) {
            String existing = find(Objects.requireNonNull(name, "name"));
            custom.put(existing == null ? name : existing, value);
            return this;
        }

        private String find(String name) {
            if (custom.containsKey(name)) {
                return name;
            }
            String key = name.toLowerCase(Locale.ROOT);
            for (String existing : custom.keySet()) {
                if (existing.toLowerCase(Locale.ROOT).equals(key)) {
                    return existing;
                }
            }
            return null;
        }

        private static Instant truncate(Instant value) {
            return value == null ? null : value.truncatedTo(ChronoUnit.SECONDS);
        }

        /** Creates the properties. */
        public DocumentProperties build() {
            return new DocumentProperties(this);
        }
    }
}
