package de.vensas.hypaxel;

import de.vensas.hypaxel.internal.DoubleFormat;
import de.vensas.hypaxel.internal.RowBuffer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.OptionalDouble;

/**
 * One row of a worksheet that is being read. Values are read by 0-based column index (A = 0), so
 * {@code row.getString(0)} is column A, as in {@code row.toList().get(0)}, and the row's position
 * {@link #index()} is 0-based too: Excel's row 1 is index 0.
 *
 * <p>{@link SheetReader} reuses one {@code Row} for all rows of a sheet: its contents are only
 * valid until the next row is read. Keep {@link #copy()}, {@link #toList()} or the values you
 * need instead of the row itself.
 *
 * <p>The typed getters ({@link #getString(int)}, {@link #getNumber(int)}, ...) do not allocate,
 * except for the {@code String} of an inline (not shared) string.
 */
public final class Row {
    private static final DateKind[] KINDS = DateKind.values();

    private final RowBuffer buffer;

    Row(RowBuffer buffer) {
        this.buffer = buffer;
    }

    /** Returns the 0-based index of the row in the worksheet: Excel's row 1 is index 0. */
    public int index() {
        return buffer.number - 1;
    }

    /** Returns the outline (grouping) level of the row, 0 to 7. */
    public int outlineLevel() {
        return buffer.outlineLevel;
    }

    /** Returns whether the row is hidden. */
    public boolean hidden() {
        return buffer.hidden;
    }

    /** Returns whether the row is the summary row of a collapsed group. */
    public boolean collapsed() {
        return buffer.collapsed;
    }

    /** Returns the height of the row in points, if the row stores one. */
    public OptionalDouble height() {
        return Double.isNaN(buffer.height) ? OptionalDouble.empty() : OptionalDouble.of(buffer.height);
    }

    /**
     * Returns the number of cells with a value. It is zero only for a row without values, which is
     * returned with {@link ReadOptions.Builder#includeEmptyRows(boolean)}.
     */
    public int cellCount() {
        return buffer.count;
    }

    /**
     * Returns the number of columns up to and including the last cell with a value (the 0-based
     * column index of that cell plus one), or 0 for a row without values. {@link #values()} and {@link #toList()}
     * have this many entries.
     */
    public int width() {
        return buffer.count == 0 ? 0 : buffer.columns[buffer.count - 1];
    }

    /**
     * Returns the 0-based column index (A = 0) of the cell at {@code index} (0 to
     * {@link #cellCount()} - 1), in column order, as the typed getters take it.
     */
    public int column(int index) {
        if (index < 0 || index >= buffer.count) {
            throw new IndexOutOfBoundsException("cell index " + index + " is outside 0.." + (buffer.count - 1));
        }
        return buffer.columns[index] - 1;
    }

    /** Returns the type of the value at a 0-based column index (A = 0); {@link CellType#EMPTY} if there is none. */
    public CellType type(int column) {
        int i = buffer.indexOf(column);
        if (i < 0) {
            return CellType.EMPTY;
        }
        return switch (buffer.types[i]) {
            case RowBuffer.SHARED, RowBuffer.TEXT -> CellType.STRING;
            case RowBuffer.NUMBER -> CellType.NUMBER;
            case RowBuffer.BOOL -> CellType.BOOLEAN;
            case RowBuffer.DATE -> CellType.DATE_TIME;
            default -> CellType.ERROR;
        };
    }

    /** Returns the value at a 0-based column index (A = 0); {@link Value#EMPTY} if there is none. */
    public Value getValue(int column) {
        int i = buffer.indexOf(column);
        return i < 0 ? Value.EMPTY : value(i);
    }

    private Value value(int i) {
        return switch (buffer.types[i]) {
            case RowBuffer.SHARED, RowBuffer.TEXT -> Value.of(buffer.string(i));
            case RowBuffer.NUMBER -> Value.of(buffer.numbers[i]);
            case RowBuffer.BOOL -> Value.of(buffer.numbers[i] != 0);
            case RowBuffer.DATE -> Value.of(dateTime(i));
            default -> Value.error(buffer.string(i));
        };
    }

    private ExcelDateTime dateTime(int i) {
        return new ExcelDateTime(buffer.numbers[i], KINDS[buffer.kinds[i] - 1], buffer.date1904);
    }

    /**
     * Returns the text of the string cell at a 0-based column index (A = 0), or null if the cell is
     * empty or holds another type.
     */
    public String getString(int column) {
        int i = buffer.indexOf(column);
        if (i < 0) {
            return null;
        }
        byte type = buffer.types[i];
        return type == RowBuffer.SHARED || type == RowBuffer.TEXT ? buffer.string(i) : null;
    }

    /**
     * Returns the number of a numeric cell or the serial of a date cell at a 0-based column index
     * (A = 0), or {@code NaN} if the cell is empty or holds another type. Excel cannot store
     * {@code NaN}, so it only means "no number".
     */
    public double getNumber(int column) {
        int i = buffer.indexOf(column);
        if (i < 0) {
            return Double.NaN;
        }
        byte type = buffer.types[i];
        return type == RowBuffer.NUMBER || type == RowBuffer.DATE ? buffer.numbers[i] : Double.NaN;
    }

    /**
     * Returns the value of the boolean cell at a 0-based column index (A = 0), or null if the cell
     * is empty or holds another type.
     */
    public Boolean getBoolean(int column) {
        int i = buffer.indexOf(column);
        return i >= 0 && buffer.types[i] == RowBuffer.BOOL ? Boolean.valueOf(buffer.numbers[i] != 0) : null;
    }

    /**
     * Returns the date, time or duration of the date cell at a 0-based column index (A = 0), or
     * null if the cell is empty or holds another type.
     */
    public ExcelDateTime getDateTime(int column) {
        int i = buffer.indexOf(column);
        return i >= 0 && buffer.types[i] == RowBuffer.DATE ? dateTime(i) : null;
    }

    /**
     * Returns the date and time of the date cell at a 0-based column index (A = 0), or null if the
     * cell holds another type or its serial is not a representable date. See
     * {@link ExcelDateTime#toLocalDateTime()}.
     */
    public LocalDateTime getLocalDateTime(int column) {
        ExcelDateTime date = getDateTime(column);
        return date == null ? null : date.toLocalDateTime();
    }

    /**
     * Returns the code of the error cell at a 0-based column index (A = 0), such as {@code #N/A},
     * or null if the cell holds another type.
     */
    public String getError(int column) {
        int i = buffer.indexOf(column);
        return i >= 0 && buffer.types[i] == RowBuffer.ERROR ? buffer.string(i) : null;
    }

    /**
     * Returns the value at a 0-based column index (A = 0) as a plain Java object, or null if there
     * is none.
     * See {@link Value#toObject()}.
     */
    public Object getObject(int column) {
        int i = buffer.indexOf(column);
        if (i < 0) {
            return null;
        }
        return switch (buffer.types[i]) {
            case RowBuffer.SHARED, RowBuffer.TEXT, RowBuffer.ERROR -> buffer.string(i);
            case RowBuffer.NUMBER -> buffer.numbers[i];
            case RowBuffer.BOOL -> buffer.numbers[i] != 0;
            default -> dateTime(i).toObject();
        };
    }

    /**
     * Returns the value at a 0-based column index (A = 0) as text, roughly as Excel's General
     * format shows it, or an empty string if there is none. See {@link Value#toString()}.
     */
    public String getText(int column) {
        int i = buffer.indexOf(column);
        if (i < 0) {
            return "";
        }
        return switch (buffer.types[i]) {
            case RowBuffer.SHARED, RowBuffer.TEXT, RowBuffer.ERROR -> buffer.string(i);
            case RowBuffer.NUMBER -> DoubleFormat.toString(buffer.numbers[i]);
            case RowBuffer.BOOL -> buffer.numbers[i] != 0 ? "TRUE" : "FALSE";
            default -> dateTime(i).toString();
        };
    }

    /**
     * For text from the shared string table at a 0-based column index (A = 0), returns its index
     * in that table, otherwise -1. Equal indices mean equal text, so callers can convert each shared
     * string once and reuse the result.
     */
    public int sharedStringIndex(int column) {
        int i = buffer.indexOf(column);
        return i >= 0 && buffer.types[i] == RowBuffer.SHARED ? buffer.starts[i] : -1;
    }

    /** Returns the cells that have a value, in column order, with their 0-based column indexes. */
    public List<CellValue> cells() {
        List<CellValue> cells = new ArrayList<>(buffer.count);
        for (int i = 0; i < buffer.count; i++) {
            cells.add(new CellValue(buffer.columns[i] - 1, value(i)));
        }
        return Collections.unmodifiableList(cells);
    }

    /**
     * Returns the values of the first {@link #width()} columns, with {@link Value#EMPTY} for gaps:
     * entry {@code i} is the value at column index {@code i}, as {@link #getValue(int)} returns it.
     */
    public List<Value> values() {
        Value[] values = new Value[width()];
        Arrays.fill(values, Value.EMPTY);
        for (int i = 0; i < buffer.count; i++) {
            values[buffer.columns[i] - 1] = value(i);
        }
        return Collections.unmodifiableList(Arrays.asList(values));
    }

    /**
     * Returns the values of the first {@link #width()} columns as plain Java objects (see
     * {@link #getObject(int)}), with null for gaps: entry {@code i} is the value at column index
     * {@code i}. The list is a new, modifiable list.
     */
    public List<Object> toList() {
        Object[] values = new Object[width()];
        for (int i = 0; i < buffer.count; i++) {
            values[buffer.columns[i] - 1] = getObject(buffer.columns[i] - 1);
        }
        return new ArrayList<>(Arrays.asList(values));
    }

    /** Returns an independent copy that is not overwritten when the next row is read. */
    public Row copy() {
        return new Row(buffer.copy());
    }

    /** Returns the 0-based row index and the values, e.g. {@code 2: [Widget, , 12.5]} for Excel's row 3. */
    @Override
    public String toString() {
        StringBuilder out = new StringBuilder().append(index()).append(": [");
        for (int column = 0; column < width(); column++) {
            if (column > 0) {
                out.append(", ");
            }
            out.append(getText(column));
        }
        return out.append(']').toString();
    }
}
