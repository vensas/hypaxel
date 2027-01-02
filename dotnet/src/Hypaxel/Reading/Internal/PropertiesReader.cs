using System.Globalization;
using System.Text;

namespace Hypaxel.Internal.Reading;

/// <summary>Reads the document property parts (<c>docProps/core.xml</c>, <c>app.xml</c>, <c>custom.xml</c>).</summary>
internal static class PropertiesReader
{
    /// <summary>Most custom properties read from one workbook.</summary>
    public const int MaxCustomProperties = 10_000;

    /// <summary>Most text (UTF-8 bytes) read from the property parts together.</summary>
    public const long MaxPropertyBytes = 16L * 1024 * 1024;

    public static void ParseCore(Utf8XmlReader xml, DocumentProperties properties, CharBuffer buffer, ref long budget)
    {
        while (NextChild(xml) is { } token)
        {
            var name = xml.Name;
            var field = name.SequenceEqual("title"u8) ? 1
                : name.SequenceEqual("subject"u8) ? 2
                : name.SequenceEqual("creator"u8) ? 3
                : name.SequenceEqual("keywords"u8) ? 4
                : name.SequenceEqual("description"u8) ? 5
                : name.SequenceEqual("lastModifiedBy"u8) ? 6
                : name.SequenceEqual("category"u8) ? 7
                : name.SequenceEqual("contentStatus"u8) ? 8
                : name.SequenceEqual("created"u8) ? 9
                : name.SequenceEqual("modified"u8) ? 10
                : 0;
            if (field == 0 || ReadText(xml, token, buffer, ref budget) is not { } text)
            {
                continue;
            }

            switch (field)
            {
                case 1: properties.Title = text; break;
                case 2: properties.Subject = text; break;
                case 3: properties.Author = text; break;
                case 4: properties.Keywords = text; break;
                case 5: properties.Description = text; break;
                case 6: properties.LastModifiedBy = text; break;
                case 7: properties.Category = text; break;
                case 8: properties.Status = text; break;
                case 9: properties.Created = DocumentProperties.ParseDate(text); break;
                default: properties.Modified = DocumentProperties.ParseDate(text); break;
            }
        }
    }

    public static void ParseExtended(Utf8XmlReader xml, DocumentProperties properties, CharBuffer buffer, ref long budget)
    {
        while (NextChild(xml) is { } token)
        {
            var name = xml.Name;
            var field = name.SequenceEqual("Company"u8) ? 1 : name.SequenceEqual("Manager"u8) ? 2 : name.SequenceEqual("Application"u8) ? 3 : 0;
            if (field == 0 || ReadText(xml, token, buffer, ref budget) is not { } text)
            {
                continue;
            }

            switch (field)
            {
                case 1: properties.Company = text; break;
                case 2: properties.Manager = text; break;
                default: properties.Application = text; break;
            }
        }
    }

    public static void ParseCustom(Utf8XmlReader xml, DocumentProperties properties, CharBuffer buffer, ref long budget)
    {
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        while (NextChild(xml) is { } token)
        {
            if (!xml.Name.SequenceEqual("property"u8))
            {
                continue;
            }

            var name = XmlAttributes.TryGet(xml.Attributes, "name"u8, out var raw) ? XmlText.DecodeAttribute(raw) : null;
            if (name is not null)
            {
                Charge(xml, ref budget, Encoding.UTF8.GetByteCount(name));
            }

            if (token == XmlToken.Empty)
            {
                continue;
            }

            // The value is the property's one child element; the first that converts is kept.
            object? value = null;
            var depth = xml.Depth;
            while (true)
            {
                var next = xml.Next();
                if (next == XmlToken.End && xml.Depth < depth)
                {
                    break;
                }

                if (next is not (XmlToken.Start or XmlToken.Empty))
                {
                    continue;
                }

                var kind = xml.Name.ToArray();
                var text = ReadText(xml, next, buffer, ref budget, keepBlank: true)!;
                value ??= Convert(kind, text);
            }

            if (value is null || string.IsNullOrEmpty(name))
            {
                continue;
            }

            if (seen.Add(name))
            {
                if (properties.Custom.Count >= MaxCustomProperties)
                {
                    throw XlsxReadException.LimitExceeded(xml.Part, $"The workbook has more than {MaxCustomProperties} custom properties.");
                }

                properties.AddCustom(name, value);
            }
            else
            {
                properties.SetCustomValue(name, value);
            }
        }
    }

    /// <summary>
    /// Converts a <c>vt:</c> value. Types without a counterpart (vectors, blobs, currency, errors) give null, and the
    /// property is left out; a date that cannot be parsed is kept as text.
    /// </summary>
    private static object? Convert(ReadOnlySpan<byte> kind, string text)
    {
        if (kind.SequenceEqual("lpwstr"u8) || kind.SequenceEqual("lpstr"u8) || kind.SequenceEqual("bstr"u8))
        {
            return text;
        }

        if (kind.SequenceEqual("i1"u8) || kind.SequenceEqual("i2"u8) || kind.SequenceEqual("i4"u8) || kind.SequenceEqual("i8"u8)
            || kind.SequenceEqual("int"u8) || kind.SequenceEqual("ui1"u8) || kind.SequenceEqual("ui2"u8) || kind.SequenceEqual("ui4"u8)
            || kind.SequenceEqual("ui8"u8) || kind.SequenceEqual("uint"u8) || kind.SequenceEqual("r4"u8) || kind.SequenceEqual("r8"u8)
            || kind.SequenceEqual("decimal"u8))
        {
            return double.TryParse(text.AsSpan().Trim(" \t\r\n"), NumberStyles.Float, CultureInfo.InvariantCulture, out var number) && double.IsFinite(number)
                ? number
                : null;
        }

        if (kind.SequenceEqual("bool"u8))
        {
            return text.AsSpan().Trim(" \t\r\n") switch
            {
                "true" or "1" => true,
                "false" or "0" => false,
                _ => null,
            };
        }

        if (kind.SequenceEqual("filetime"u8) || kind.SequenceEqual("date"u8))
        {
            return DocumentProperties.ParseDate(text) is { } date ? date : text;
        }

        return null;
    }

    /// <summary>
    /// Advances to the next child of the root element and returns its token (<see cref="XmlToken.Start"/> or
    /// <see cref="XmlToken.Empty"/>), or null at the end of the part. Deeper elements are skipped.
    /// </summary>
    private static XmlToken? NextChild(Utf8XmlReader xml)
    {
        while (true)
        {
            var token = xml.Next();
            switch (token)
            {
                case XmlToken.Eof:
                    return null;
                case XmlToken.Start when xml.Depth == 2:
                case XmlToken.Empty when xml.Depth == 1:
                    return token;
                case XmlToken.Start when xml.Depth > 2:
                    xml.SkipElement();
                    break;
            }
        }
    }

    /// <summary>
    /// Reads the text of the element whose start tag was just read, consuming its end tag. Empty and white-space-only
    /// text gives null (LibreOffice writes empty elements for fields that are not set), unless <paramref name="keepBlank"/>.
    /// </summary>
    private static string? ReadText(Utf8XmlReader xml, XmlToken token, CharBuffer buffer, ref long budget, bool keepBlank = false)
    {
        buffer.Clear();
        if (token == XmlToken.Start)
        {
            var target = xml.Depth - 1;
            while (true)
            {
                string? error = null;
                var next = xml.Next();
                if (next == XmlToken.End && xml.Depth == target)
                {
                    break;
                }

                if (next == XmlToken.Text)
                {
                    error = XmlText.Decode(buffer, xml.Value, entities: true, excelEscapes: false);
                }
                else if (next == XmlToken.CData)
                {
                    error = XmlText.Decode(buffer, xml.Value, entities: false, excelEscapes: false);
                }

                if (error is not null)
                {
                    throw xml.Malformed(error);
                }

                // Each character takes at least one byte of UTF-8, so this bounds the text before it is charged exactly.
                if (buffer.Length > budget)
                {
                    Charge(xml, ref budget, buffer.Length);
                }
            }
        }

        var text = buffer.Span;
        Charge(xml, ref budget, Encoding.UTF8.GetByteCount(text));
        return keepBlank || !text.IsWhiteSpace() ? text.ToString() : null;
    }

    private static void Charge(Utf8XmlReader xml, ref long budget, long bytes)
    {
        budget -= bytes;
        if (budget < 0)
        {
            throw XlsxReadException.LimitExceeded(xml.Part, $"The document properties hold more than {MaxPropertyBytes} bytes of text.");
        }
    }
}
