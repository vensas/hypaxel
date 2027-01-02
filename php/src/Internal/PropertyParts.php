<?php

declare(strict_types=1);

namespace Vensas\Hypaxel\Internal;

use Vensas\Hypaxel\DocumentProperties;
use Vensas\Hypaxel\Exception\InvalidArgumentException;

/**
 * Validates document properties and renders the `docProps/core.xml`, `docProps/app.xml` and
 * `docProps/custom.xml` parts in use.
 *
 * @internal
 */
final class PropertyParts
{
    public const CORE = 'docProps/core.xml';
    public const EXTENDED = 'docProps/app.xml';
    public const CUSTOM = 'docProps/custom.xml';

    /** Longest property name Excel accepts. */
    private const MAX_NAME_CHARS = 255;

    /** Seconds from 1970-01-01 to 0001-01-01 and to 10000-01-01. */
    private const MIN_UNIX = -62_135_596_800;
    private const MAX_UNIX = 253_402_300_800;

    /** Characters XML 1.0 cannot hold; the `u` flag also rejects invalid UTF-8. */
    private const INVALID_TEXT = '/[\x00-\x08\x0B\x0C\x0E-\x1F\x{FFFE}\x{FFFF}]/u';

    /**
     * Escapes XML specials only: property text is not subject to Excel's `_xHHHH_` escapes. Tab,
     * line feed and carriage return become references, so that they survive in attribute values.
     */
    private const ESCAPES = ['&' => '&amp;', '<' => '&lt;', '>' => '&gt;', '"' => '&quot;', "\t" => '&#9;', "\n" => '&#10;', "\r" => '&#13;'];

    /**
     * The XML of each part in use by part name, in the order core, extended, custom; empty when
     * nothing is set.
     *
     * @return array<string, string>
     *
     * @throws InvalidArgumentException if text holds a character XML cannot store or is not valid
     *                                  UTF-8, a custom property name is empty, longer than 255
     *                                  characters or repeated (ignoring case), a custom value is
     *                                  not text, a number, a boolean or a date, a number is not
     *                                  finite, or a date lies outside the years 1 to 9999
     */
    public static function render(DocumentProperties $p): array
    {
        $core = [
            'dc:title' => $p->title,
            'dc:subject' => $p->subject,
            'dc:creator' => $p->author,
            'cp:keywords' => $p->keywords,
            'dc:description' => $p->description,
            'cp:lastModifiedBy' => $p->lastModifiedBy,
            'cp:category' => $p->category,
            'cp:contentStatus' => $p->status,
        ];
        $extended = ['Application' => $p->application, 'Manager' => $p->manager, 'Company' => $p->company];
        foreach ([...$core, ...$extended] as $text) {
            if ($text !== null) {
                self::checkText($text);
            }
        }
        $created = $p->created === null ? null : self::date($p->created);
        $modified = $p->modified === null ? null : self::date($p->modified);
        $custom = self::customProperties($p->custom);

        $parts = [];
        $x = '';
        foreach ($core as $name => $text) {
            if ($text !== null) {
                $x .= self::element($name, $text);
            }
        }
        foreach (['dcterms:created' => $created, 'dcterms:modified' => $modified] as $name => $date) {
            if ($date !== null) {
                $x .= '<' . $name . ' xsi:type="dcterms:W3CDTF">' . $date . '</' . $name . '>';
            }
        }
        if ($x !== '') {
            $parts[self::CORE] = Xml::DECLARATION . '<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"'
                . ' xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/"'
                . ' xmlns:dcmitype="http://purl.org/dc/dcmitype/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">'
                . $x . '</cp:coreProperties>';
        }

        $x = '';
        foreach ($extended as $name => $text) {
            if ($text !== null) {
                $x .= self::element($name, $text);
            }
        }
        if ($x !== '') {
            $parts[self::EXTENDED] = Xml::DECLARATION . '<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"'
                . ' xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">' . $x . '</Properties>';
        }

        if ($custom !== '') {
            $parts[self::CUSTOM] = Xml::DECLARATION . '<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/custom-properties"'
                . ' xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">' . $custom . '</Properties>';
        }

        return $parts;
    }

    /**
     * The `<property>` elements, or an empty string without custom properties.
     *
     * @param array<mixed> $custom
     */
    private static function customProperties(array $custom): string
    {
        $x = '';
        $seen = [];
        $pid = 2;
        foreach ($custom as $name => $value) {
            $name = (string) $name;
            if ($name === '' || \preg_match_all('/./su', $name) > self::MAX_NAME_CHARS) {
                throw new InvalidArgumentException('A custom property name must have 1 to 255 characters.');
            }
            self::checkText($name);
            $folded = Xml::foldCase($name);
            if (isset($seen[$folded])) {
                throw new InvalidArgumentException('Custom property names must be unique, ignoring case.');
            }
            $seen[$folded] = true;

            $x .= '<property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="' . $pid++ . '" name="' . \strtr($name, self::ESCAPES) . '">';
            if (\is_string($value)) {
                self::checkText($value);
                $x .= self::element('vt:lpwstr', $value);
            } elseif (\is_bool($value)) {
                $x .= $value ? '<vt:bool>true</vt:bool>' : '<vt:bool>false</vt:bool>';
            } elseif (\is_int($value) || \is_float($value)) {
                if (!\is_finite((float) $value)) {
                    throw new InvalidArgumentException('A custom property number must be finite.');
                }
                $x .= '<vt:r8>' . Xml::float((float) $value) . '</vt:r8>';
            } elseif ($value instanceof \DateTimeInterface) {
                $x .= '<vt:filetime>' . self::date($value) . '</vt:filetime>';
            } else {
                throw new InvalidArgumentException(\sprintf(
                    'Custom property "%s" must be a string, int, float, bool or DateTimeInterface, %s given.',
                    $name,
                    \get_debug_type($value),
                ));
            }
            $x .= '</property>';
        }

        return $x;
    }

    private static function checkText(string $text): void
    {
        if (\preg_match(self::INVALID_TEXT, $text) !== 0) {
            throw new InvalidArgumentException('Document property text must be valid UTF-8 without control characters that XML cannot hold.');
        }
    }

    /**
     * `2024-05-01T12:30:00Z`: UTC, fractions of a second dropped.
     */
    private static function date(\DateTimeInterface $date): string
    {
        $seconds = $date->getTimestamp();
        if ($seconds < self::MIN_UNIX || $seconds >= self::MAX_UNIX) {
            throw new InvalidArgumentException('A document property date must lie in the years 1 to 9999.');
        }

        return \gmdate('Y-m-d\TH:i:s\Z', $seconds);
    }

    private static function element(string $name, string $text): string
    {
        return '<' . $name . '>' . \strtr($text, self::ESCAPES) . '</' . $name . '>';
    }
}
