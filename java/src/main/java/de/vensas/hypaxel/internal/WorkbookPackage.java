package de.vensas.hypaxel.internal;

import de.vensas.hypaxel.DocumentProperties;
import de.vensas.hypaxel.ExcelTable;
import de.vensas.hypaxel.MergedRange;
import de.vensas.hypaxel.SheetInfo;
import de.vensas.hypaxel.SheetKind;
import de.vensas.hypaxel.SheetVisibility;
import de.vensas.hypaxel.XlsxException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** The structure of an XLSX package: its parts, sheets, date system and cell formats. */
public final class WorkbookPackage {
    /** Most relationships to other parts that one part may have; links to external targets are not kept and do not count. */
    static final int MAX_RELATIONSHIPS = 65_536;

    private static final String NOT_A_WORKBOOK = "the package has no workbook part; it may be a Word or PowerPoint file";

    private static final byte[] RELATIONSHIP = Ascii.bytes("Relationship");
    private static final byte[] ID = Ascii.bytes("Id");
    private static final byte[] TYPE = Ascii.bytes("Type");
    private static final byte[] TARGET = Ascii.bytes("Target");
    private static final byte[] TARGET_MODE = Ascii.bytes("TargetMode");
    private static final byte[] WORKBOOK = Ascii.bytes("workbook");
    private static final byte[] WORKBOOK_PR = Ascii.bytes("workbookPr");
    private static final byte[] DATE_1904 = Ascii.bytes("date1904");
    private static final byte[] SHEET = Ascii.bytes("sheet");
    private static final byte[] NAME = Ascii.bytes("name");
    private static final byte[] STATE = Ascii.bytes("state");
    private static final byte[] R_ID = Ascii.bytes("id");

    record Relationship(String id, String type, String target) {
        /**
         * Matches the last segment of the relationship type, so that both Transitional and
         * Strict Office Open XML namespaces are accepted.
         */
        boolean is(String kind) {
            return type.substring(type.lastIndexOf('/') + 1).equals(kind);
        }
    }

    private final ZipArchive archive;
    private final List<SheetInfo> sheets;
    private final List<String> sheetParts;
    private final DateStyles styles;
    private final String sharedStringsPart;
    private final boolean date1904;
    private final int maxToken;

    private WorkbookPackage(ZipArchive archive, List<SheetInfo> sheets, List<String> sheetParts, DateStyles styles,
            String sharedStringsPart, boolean date1904, int maxToken) {
        this.maxToken = maxToken;
        this.archive = archive;
        this.sheets = sheets;
        this.sheetParts = sheetParts;
        this.styles = styles;
        this.sharedStringsPart = sharedStringsPart;
        this.date1904 = date1904;
    }

    /** Reads the package structure; XML tokens may hold up to {@code maxToken} bytes (see {@link XmlReader}). */
    public static WorkbookPackage read(ReadSource source, int maxToken) throws IOException {
        ZipArchive archive = ZipArchive.read(source);

        String workbookPart = "xl/workbook.xml";
        List<Relationship> rootRels = relationships(archive, "_rels/.rels", maxToken);
        if (rootRels != null) {
            for (Relationship r : rootRels) {
                if (r.is("officeDocument")) {
                    workbookPart = r.target;
                    break;
                }
            }
        }
        if (archive.find(workbookPart) == null) {
            throw new XlsxException(XlsxException.Kind.INVALID_FILE, NOT_A_WORKBOOK);
        }

        List<Relationship> rels = relationships(archive, relsPath(workbookPart), maxToken);
        if (rels == null) {
            rels = List.of();
        }

        List<SheetInfo> sheets = new ArrayList<>();
        List<String> sheetParts = new ArrayList<>();
        boolean date1904 = readWorkbook(archive, workbookPart, rels, sheets, sheetParts, maxToken);

        DateStyles styles = DateStyles.NONE;
        String sharedStringsPart = null;
        for (Relationship r : rels) {
            if (styles == DateStyles.NONE && r.is("styles") && archive.find(r.target) != null) {
                XmlReader xml = open(archive, r.target, maxToken);
                try {
                    styles = DateStyles.parse(xml);
                } finally {
                    xml.close();
                }
            } else if (sharedStringsPart == null && r.is("sharedStrings") && archive.find(r.target) != null) {
                sharedStringsPart = r.target;
            }
        }
        return new WorkbookPackage(archive, Collections.unmodifiableList(sheets), sheetParts, styles, sharedStringsPart, date1904, maxToken);
    }

    public List<SheetInfo> sheets() {
        return sheets;
    }

    public boolean date1904() {
        return date1904;
    }

    public DateStyles styles() {
        return styles;
    }

    public SharedStringTable readSharedStrings(long maxBytes) throws IOException {
        if (sharedStringsPart == null) {
            return SharedStringTable.EMPTY;
        }
        XmlReader xml = open(archive, sharedStringsPart, maxToken);
        try {
            return SharedStringTable.parse(xml, maxBytes);
        } finally {
            xml.close();
        }
    }

    /** Opens the worksheet part of the sheet at {@code index}. */
    public XmlReader openSheet(int index) throws IOException {
        SheetInfo info = sheets.get(index);
        if (info.kind() == SheetKind.CHARTSHEET) {
            throw new XlsxException(XlsxException.Kind.UNSUPPORTED, "\"" + info.name() + "\" is a chart sheet and has no cells");
        }
        return openWorksheetPart(index);
    }

    /**
     * Reads the merged ranges of the sheet at {@code index} in a pass over its worksheet part that
     * skips the cell data (see {@link MergedRangeParser#parse}); a chart sheet has none.
     */
    public List<MergedRange> readMergedRanges(int index, int maxMergedRanges) throws IOException {
        if (sheets.get(index).kind() == SheetKind.CHARTSHEET) {
            return List.of();
        }
        XmlReader xml = openWorksheetPart(index);
        try {
            return MergedRangeParser.parse(xml, maxMergedRanges);
        } finally {
            xml.close();
        }
    }

    private XmlReader openWorksheetPart(int index) throws IOException {
        SheetInfo info = sheets.get(index);
        String part = sheetParts.get(index);
        if (part == null) {
            throw new XlsxException(XlsxException.Kind.MALFORMED, "xl/workbook.xml",
                    "sheet \"" + info.name() + "\" has no relationship to a worksheet part");
        }
        if (archive.find(part) == null) {
            throw new XlsxException(XlsxException.Kind.MALFORMED, part, "the worksheet part of sheet \"" + info.name() + "\" is missing");
        }
        return open(archive, part, maxToken);
    }

    /**
     * Reads the tables of the sheet at {@code index} from their own parts, from top to bottom, then
     * left to right; at most {@code maxTables}, holding at most {@code maxTableBytes} of names (see
     * {@link TableParser#parse}). A relationship to a part missing from the package is skipped, but
     * still counts against {@code maxTables}.
     */
    public List<ExcelTable> readTables(int index, int maxTables, long maxTableBytes) throws IOException {
        String part = sheetParts.get(index);
        if (part == null) {
            return List.of();
        }
        List<Relationship> rels = relationships(archive, relsPath(part), maxToken);
        if (rels == null) {
            return List.of();
        }
        Set<String> targets = new LinkedHashSet<>();
        int count = 0;
        for (Relationship r : rels) {
            if (!r.is("table")) {
                continue;
            }
            if (++count > maxTables) {
                throw new XlsxException(XlsxException.Kind.LIMIT_EXCEEDED, part,
                        "the worksheet has more than " + maxTables + " tables (ReadOptions.maxTables)");
            }
            if (archive.find(r.target) != null) {
                targets.add(r.target);
            }
        }
        List<ExcelTable> tables = new ArrayList<>(targets.size());
        long[] budget = {maxTableBytes};
        for (String target : targets) {
            XmlReader xml = open(archive, target, maxToken);
            try {
                tables.add(TableParser.parse(xml, budget));
            } finally {
                xml.close();
            }
        }
        tables.sort(Comparator.comparingInt(ExcelTable::firstRow).thenComparingInt(ExcelTable::firstColumn));
        return Collections.unmodifiableList(tables);
    }

    /**
     * Reads the core, extended and custom document properties from the parts that the package
     * relationships name, or from {@code docProps/core.xml}, {@code app.xml} and {@code custom.xml}
     * without such a relationship. Missing parts are skipped.
     */
    public DocumentProperties readProperties() throws IOException {
        List<Relationship> rels = relationships(archive, "_rels/.rels", maxToken);
        String[] parts = {
            propertyPart(rels, "docProps/core.xml", "core-properties"),
            propertyPart(rels, "docProps/app.xml", "extended-properties", "extendedProperties"),
            propertyPart(rels, "docProps/custom.xml", "custom-properties", "customProperties"),
        };
        PropertyParser parser = new PropertyParser();
        for (int i = 0; i < parts.length; i++) {
            if (archive.find(parts[i]) == null) {
                continue;
            }
            XmlReader xml = open(archive, parts[i], maxToken);
            try {
                switch (i) {
                    case 0 -> parser.parseCore(xml);
                    case 1 -> parser.parseExtended(xml);
                    default -> parser.parseCustom(xml);
                }
            } finally {
                xml.close();
            }
        }
        return parser.build();
    }

    private static String propertyPart(List<Relationship> rels, String fallback, String... kinds) {
        if (rels != null) {
            for (Relationship r : rels) {
                for (String kind : kinds) {
                    if (r.is(kind)) {
                        return r.target;
                    }
                }
            }
        }
        return fallback;
    }

    private static XmlReader open(ZipArchive archive, String part, int maxToken) throws IOException {
        ZipArchive.Entry entry = archive.find(part);
        if (entry == null) {
            throw new XlsxException(XlsxException.Kind.MALFORMED, part, "the part is missing");
        }
        return new XmlReader(archive.open(entry), part, maxToken);
    }

    static List<Relationship> relationships(ZipArchive archive, String part, int maxToken) throws IOException {
        if (archive.find(part) == null) {
            return null;
        }
        String base = sourceDirectory(part);
        List<Relationship> rels = new ArrayList<>();
        XmlReader xml = open(archive, part, maxToken);
        try {
            while (true) {
                int event = xml.next();
                if (event == XmlReader.EOF) {
                    break;
                }
                if ((event != XmlReader.START && event != XmlReader.EMPTY) || !xml.nameIs(RELATIONSHIP)) {
                    continue;
                }
                String mode = xml.attribute(TARGET_MODE);
                if (mode != null && mode.equalsIgnoreCase("External")) {
                    continue;
                }
                String id = xml.attribute(ID);
                String type = xml.attribute(TYPE);
                String target = xml.attribute(TARGET);
                if (id != null && type != null && target != null) {
                    if (rels.size() >= MAX_RELATIONSHIPS) {
                        throw new XlsxException(XlsxException.Kind.LIMIT_EXCEEDED,
                                part + " has more than " + MAX_RELATIONSHIPS + " relationships");
                    }
                    rels.add(new Relationship(id, type, resolve(base, target)));
                }
            }
        } finally {
            xml.close();
        }
        return rels;
    }

    /** Reads the date system and the sheets; returns whether the 1904 date system is used. */
    private static boolean readWorkbook(ZipArchive archive, String part, List<Relationship> rels, List<SheetInfo> sheets,
            List<String> sheetParts, int maxToken) throws IOException {
        XmlReader xml = open(archive, part, maxToken);
        boolean date1904 = false;
        boolean root = true;
        try {
            while (true) {
                int event = xml.next();
                if (event == XmlReader.EOF) {
                    break;
                }
                if (event != XmlReader.START && event != XmlReader.EMPTY) {
                    continue;
                }
                if (root) {
                    root = false;
                    if (!xml.nameIs(WORKBOOK)) {
                        throw new XlsxException(XlsxException.Kind.INVALID_FILE, NOT_A_WORKBOOK);
                    }
                }
                if (xml.nameIs(WORKBOOK_PR)) {
                    String value = xml.attribute(DATE_1904);
                    date1904 = "1".equals(value) || "true".equals(value);
                } else if (xml.nameIs(SHEET)) {
                    String name = xml.attribute(NAME);
                    if (name == null) {
                        throw xml.malformed("a sheet has no name");
                    }
                    String state = xml.attribute(STATE);
                    SheetVisibility visibility = "hidden".equals(state) ? SheetVisibility.HIDDEN
                            : "veryHidden".equals(state) ? SheetVisibility.VERY_HIDDEN : SheetVisibility.VISIBLE;
                    String relId = xml.attribute(R_ID);
                    Relationship rel = null;
                    for (Relationship r : rels) {
                        if (r.id.equals(relId)) {
                            rel = r;
                            break;
                        }
                    }
                    SheetKind kind = rel == null || rel.is("worksheet") ? SheetKind.WORKSHEET
                            : rel.is("chartsheet") ? SheetKind.CHARTSHEET : SheetKind.OTHER;
                    sheets.add(new SheetInfo(name, visibility, kind));
                    sheetParts.add(rel == null ? null : rel.target);
                }
            }
        } finally {
            xml.close();
        }
        return date1904;
    }

    /**
     * The directory of a relationship part's source, e.g. {@code xl/} for
     * {@code xl/_rels/workbook.xml.rels}: targets are relative to the source part, which lives one
     * level above {@code _rels/}.
     */
    static String sourceDirectory(String relsPart) {
        int slash = relsPart.lastIndexOf('/');
        String dir = slash < 0 ? "" : relsPart.substring(0, slash);
        return dir.endsWith("_rels") ? dir.substring(0, dir.length() - "_rels".length()) : dir;
    }

    static String relsPath(String part) {
        int slash = part.lastIndexOf('/');
        return slash < 0 ? "_rels/" + part + ".rels" : part.substring(0, slash) + "/_rels/" + part.substring(slash + 1) + ".rels";
    }

    /** Resolves a relationship target against the source part's directory. */
    static String resolve(String base, String target) {
        String joined = target.startsWith("/") ? target.substring(1) : base + target;
        List<String> parts = new ArrayList<>();
        for (String segment : joined.split("[/\\\\]")) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (segment.equals("..")) {
                if (!parts.isEmpty()) {
                    parts.remove(parts.size() - 1);
                }
            } else {
                parts.add(segment);
            }
        }
        return String.join("/", parts);
    }
}
