package de.vensas.hypaxel;

import java.util.Objects;

/**
 * A cell that has a value, with its 0-based column index, as {@link Row#getValue(int)} takes it.
 *
 * @param column the 0-based column index (A = 0)
 * @param value the value; never {@link Value#EMPTY}
 */
public record CellValue(int column, Value value) {
    /** Validates the components. */
    public CellValue {
        Objects.requireNonNull(value, "value");
    }
}
