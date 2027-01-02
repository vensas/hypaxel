using System.Globalization;
using Hypaxel.Internal;

namespace Hypaxel;

/// <summary>
/// The core (<c>docProps/core.xml</c>), extended (<c>docProps/app.xml</c>) and custom
/// (<c>docProps/custom.xml</c>) document properties of a workbook, which file managers, SharePoint and
/// search show.
/// </summary>
/// <remarks>
/// Set them with <see cref="XlsxWriter.SetProperties"/>; read them with <see cref="XlsxReader.GetProperties"/>.
/// Properties left at null are not written, and a workbook without properties gets no properties parts at all,
/// so its output does not change. Dates are only written when set: the writer never stamps the current time,
/// so the same input gives the same file. Dates are stored in UTC to the second.
/// </remarks>
/// <example>
/// <code>
/// writer.SetProperties(new DocumentProperties
///     {
///         Title = "Orders 2024",
///         Author = "Finance",
///         Company = "Example GmbH",
///         Created = new DateTimeOffset(2024, 5, 1, 12, 0, 0, TimeSpan.Zero),
///     }
///     .SetCustom("Classification", "Internal")
///     .SetCustom("Revision", 3));
/// </code>
/// </example>
public sealed class DocumentProperties
{
    /// <summary>Longest custom property name Excel accepts, in characters.</summary>
    private const int MaxNameCharacters = 255;

    private readonly List<CustomProperty> _custom = [];

    /// <summary>The title (<c>dc:title</c>).</summary>
    public string? Title { get; set; }

    /// <summary>The subject (<c>dc:subject</c>).</summary>
    public string? Subject { get; set; }

    /// <summary>The author (<c>dc:creator</c>).</summary>
    public string? Author { get; set; }

    /// <summary>The keywords (<c>cp:keywords</c>).</summary>
    public string? Keywords { get; set; }

    /// <summary>The description, shown as comments (<c>dc:description</c>).</summary>
    public string? Description { get; set; }

    /// <summary>The category (<c>cp:category</c>).</summary>
    public string? Category { get; set; }

    /// <summary>The content status, such as Draft or Final (<c>cp:contentStatus</c>).</summary>
    public string? Status { get; set; }

    /// <summary>Who last modified the document (<c>cp:lastModifiedBy</c>).</summary>
    public string? LastModifiedBy { get; set; }

    /// <summary>When the document was created (<c>dcterms:created</c>); written in UTC, without fractions of a second.</summary>
    public DateTimeOffset? Created { get; set; }

    /// <summary>When the document was last modified (<c>dcterms:modified</c>); written in UTC, without fractions of a second.</summary>
    public DateTimeOffset? Modified { get; set; }

    /// <summary>The extended property <c>Company</c>.</summary>
    public string? Company { get; set; }

    /// <summary>The extended property <c>Manager</c>.</summary>
    public string? Manager { get; set; }

    /// <summary>The extended property <c>Application</c>, the program that created the document.</summary>
    public string? Application { get; set; }

    /// <summary>The custom properties in file order. Names are unique, ignoring case.</summary>
    public IReadOnlyList<CustomProperty> Custom => _custom;

    /// <summary>True if no property is set.</summary>
    public bool IsEmpty => !HasCore && !HasExtended && _custom.Count == 0;

    internal bool HasCore =>
        Title is not null || Subject is not null || Author is not null || Keywords is not null || Description is not null
        || Category is not null || Status is not null || LastModifiedBy is not null || Created is not null || Modified is not null;

    internal bool HasExtended => Company is not null || Manager is not null || Application is not null;

    /// <summary>Adds a custom text property, or replaces the value of the one with this name (ignoring case).</summary>
    /// <exception cref="ArgumentNullException"><paramref name="name"/> or <paramref name="value"/> is null.</exception>
    public DocumentProperties SetCustom(string name, string value)
    {
        ArgumentNullException.ThrowIfNull(value);
        return SetCustomValue(name, value);
    }

    /// <summary>
    /// Adds a custom number property, or replaces the value of the one with this name (ignoring case). Numbers are
    /// stored as doubles (<c>vt:r8</c>).
    /// </summary>
    /// <exception cref="ArgumentNullException"><paramref name="name"/> is null.</exception>
    public DocumentProperties SetCustom(string name, double value) => SetCustomValue(name, value);

    /// <summary>Adds a custom yes/no property, or replaces the value of the one with this name (ignoring case).</summary>
    /// <exception cref="ArgumentNullException"><paramref name="name"/> is null.</exception>
    public DocumentProperties SetCustom(string name, bool value) => SetCustomValue(name, value);

    /// <summary>
    /// Adds a custom date property, or replaces the value of the one with this name (ignoring case). The date is
    /// written in UTC, without fractions of a second.
    /// </summary>
    /// <exception cref="ArgumentNullException"><paramref name="name"/> is null.</exception>
    public DocumentProperties SetCustom(string name, DateTimeOffset value) => SetCustomValue(name, value);

    /// <summary>
    /// The value of the custom property with this name, ignoring case: a <see cref="string"/>, <see cref="double"/>,
    /// <see cref="bool"/> or <see cref="DateTimeOffset"/>, or null if there is none.
    /// </summary>
    public object? GetCustom(string name)
    {
        ArgumentNullException.ThrowIfNull(name);
        var i = IndexOfCustom(name);
        return i < 0 ? null : _custom[i].Value;
    }

    /// <summary>Removes the custom property with this name, ignoring case. Returns false if there is none.</summary>
    public bool RemoveCustom(string name)
    {
        ArgumentNullException.ThrowIfNull(name);
        var i = IndexOfCustom(name);
        if (i < 0)
        {
            return false;
        }

        _custom.RemoveAt(i);
        return true;
    }

    /// <summary>Appends a custom property whose name the caller knows to be new.</summary>
    internal void AddCustom(string name, object value) => _custom.Add(new CustomProperty(name, value));

    internal DocumentProperties SetCustomValue(string name, object value)
    {
        ArgumentNullException.ThrowIfNull(name);
        var i = IndexOfCustom(name);
        if (i < 0)
        {
            _custom.Add(new CustomProperty(name, value));
        }
        else
        {
            _custom[i] = _custom[i] with { Value = value };
        }

        return this;
    }

    private int IndexOfCustom(string name) => _custom.FindIndex(p => string.Equals(p.Name, name, StringComparison.OrdinalIgnoreCase));

    /// <summary>A copy, so that later changes to the caller's instance do not reach the writer.</summary>
    internal DocumentProperties Clone()
    {
        var copy = new DocumentProperties
        {
            Title = Title,
            Subject = Subject,
            Author = Author,
            Keywords = Keywords,
            Description = Description,
            Category = Category,
            Status = Status,
            LastModifiedBy = LastModifiedBy,
            Created = Created,
            Modified = Modified,
            Company = Company,
            Manager = Manager,
            Application = Application,
        };
        copy._custom.AddRange(_custom);
        return copy;
    }

    /// <summary>
    /// Checks what the writer cannot store: text with characters XML 1.0 cannot hold, custom property names that
    /// are empty, longer than 255 characters or repeated (ignoring case), and numbers that are not finite.
    /// </summary>
    internal void Validate()
    {
        foreach (var text in (ReadOnlySpan<string?>)[Title, Subject, Author, Keywords, Description, Category, Status, LastModifiedBy, Company, Manager, Application])
        {
            CheckText(text);
        }

        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var property in _custom)
        {
            var characters = CountCharacters(property.Name);
            if (characters is < 1 or > MaxNameCharacters)
            {
                throw new ArgumentException("A custom property name must have 1 to 255 characters.", "properties");
            }

            CheckText(property.Name);
            if (!seen.Add(property.Name))
            {
                throw new ArgumentException($"Custom property names must be unique, ignoring case: '{property.Name}' is repeated.", "properties");
            }

            switch (property.Value)
            {
                case string text:
                    CheckText(text);
                    break;
                case double number when !double.IsFinite(number):
                    throw new ArgumentException($"The custom property '{property.Name}' must be a finite number.", "properties");
            }
        }
    }

    private static void CheckText(string? text)
    {
        if (text is null)
        {
            return;
        }

        for (var i = 0; i < text.Length; i++)
        {
            var c = text[i];
            if (char.IsHighSurrogate(c) && i + 1 < text.Length && char.IsLowSurrogate(text[i + 1]))
            {
                i++;
            }
            else if ((c < ' ' && c is not ('\t' or '\n' or '\r')) || char.IsSurrogate(c) || c is '\uFFFE' or '\uFFFF')
            {
                throw new ArgumentException("Document property text contains a control character that XML cannot hold.", "properties");
            }
        }
    }

    /// <summary>Characters (Unicode scalar values), counting a surrogate pair once.</summary>
    private static int CountCharacters(string text)
    {
        var count = text.Length;
        for (var i = 0; i + 1 < text.Length; i++)
        {
            if (char.IsHighSurrogate(text[i]) && char.IsLowSurrogate(text[i + 1]))
            {
                count--;
                i++;
            }
        }

        return count;
    }

    // ------------------------------------------------------------------ serialization

    internal void WriteCore(Utf8XmlBuffer x)
    {
        x.WriteRaw(Xml.Declaration);
        x.WriteRaw("<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"u8);
        WriteElement(x, "dc:title"u8, Title);
        WriteElement(x, "dc:subject"u8, Subject);
        WriteElement(x, "dc:creator"u8, Author);
        WriteElement(x, "cp:keywords"u8, Keywords);
        WriteElement(x, "dc:description"u8, Description);
        WriteElement(x, "cp:lastModifiedBy"u8, LastModifiedBy);
        WriteElement(x, "cp:category"u8, Category);
        WriteElement(x, "cp:contentStatus"u8, Status);
        if (Created is { } created)
        {
            x.WriteRaw("<dcterms:created xsi:type=\"dcterms:W3CDTF\">"u8);
            WriteDate(x, created);
            x.WriteRaw("</dcterms:created>"u8);
        }

        if (Modified is { } modified)
        {
            x.WriteRaw("<dcterms:modified xsi:type=\"dcterms:W3CDTF\">"u8);
            WriteDate(x, modified);
            x.WriteRaw("</dcterms:modified>"u8);
        }

        x.WriteRaw("</cp:coreProperties>"u8);
    }

    internal void WriteExtended(Utf8XmlBuffer x)
    {
        x.WriteRaw(Xml.Declaration);
        x.WriteRaw("<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\" xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">"u8);
        WriteElement(x, "Application"u8, Application);
        WriteElement(x, "Manager"u8, Manager);
        WriteElement(x, "Company"u8, Company);
        x.WriteRaw("</Properties>"u8);
    }

    internal void WriteCustom(Utf8XmlBuffer x)
    {
        x.WriteRaw(Xml.Declaration);
        x.WriteRaw("<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/custom-properties\" xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">"u8);
        for (var i = 0; i < _custom.Count; i++)
        {
            var property = _custom[i];
            x.WriteRaw("<property fmtid=\"{D5CDD505-2E9C-101B-9397-08002B2CF9AE}\" pid=\""u8);
            x.Write(i + 2);
            x.WriteRaw("\" name=\""u8);
            x.WriteXmlEscaped(property.Name);
            x.WriteRaw("\">"u8);
            switch (property.Value)
            {
                case string text:
                    WriteElement(x, "vt:lpwstr"u8, text);
                    break;
                case double number:
                    x.WriteRaw("<vt:r8>"u8);
                    x.Write(number);
                    x.WriteRaw("</vt:r8>"u8);
                    break;
                case bool flag:
                    x.WriteRaw(flag ? "<vt:bool>true</vt:bool>"u8 : "<vt:bool>false</vt:bool>"u8);
                    break;
                case DateTimeOffset date:
                    x.WriteRaw("<vt:filetime>"u8);
                    WriteDate(x, date);
                    x.WriteRaw("</vt:filetime>"u8);
                    break;
            }

            x.WriteRaw("</property>"u8);
        }

        x.WriteRaw("</Properties>"u8);
    }

    private static void WriteElement(Utf8XmlBuffer x, ReadOnlySpan<byte> name, string? text)
    {
        if (text is null)
        {
            return;
        }

        x.WriteByte((byte)'<');
        x.WriteRaw(name);
        x.WriteByte((byte)'>');
        x.WriteXmlEscaped(text);
        x.WriteRaw("</"u8);
        x.WriteRaw(name);
        x.WriteByte((byte)'>');
    }

    /// <summary>Writes <c>2024-05-01T12:30:00Z</c>: the date in UTC, without fractions of a second.</summary>
    private static void WriteDate(Utf8XmlBuffer x, DateTimeOffset date)
    {
        var span = x.GetSpan(32);
        date.UtcDateTime.TryFormat(span, out var written, "yyyy'-'MM'-'dd'T'HH':'mm':'ss'Z'", CultureInfo.InvariantCulture);
        x.Advance(written);
    }

    /// <summary>
    /// Parses a W3CDTF date as the properties parts store it: <c>2024-05-01T12:30:00Z</c>, with optional fractional
    /// seconds (dropped) and a <c>Z</c>, <c>+hh:mm</c> or <c>-hh:mm</c> offset (a missing offset is read as UTC), or a
    /// date alone, a year and month, or a year. Returns the time in UTC, or null if the text is not such a date.
    /// </summary>
    internal static DateTimeOffset? ParseDate(ReadOnlySpan<char> text)
    {
        var s = text.Trim(" \t\r\n");
        int month = 1, day = 1, hour = 0, minute = 0, second = 0, offset = 0;
        if (!Number(s, 0, 4, out var year))
        {
            return null;
        }

        var at = 4;
        if (At(s, at) == '-')
        {
            if (!Number(s, 5, 2, out month))
            {
                return null;
            }

            at = 7;
            if (At(s, at) == '-')
            {
                if (!Number(s, 8, 2, out day))
                {
                    return null;
                }

                at = 10;
            }
        }

        if (at == 10 && At(s, at) is 'T' or 't' or ' ')
        {
            if (!Number(s, 11, 2, out hour) || At(s, 13) != ':' || !Number(s, 14, 2, out minute))
            {
                return null;
            }

            at = 16;
            if (At(s, at) == ':')
            {
                if (!Number(s, 17, 2, out second))
                {
                    return null;
                }

                at = 19;
                if (At(s, at) == '.')
                {
                    var start = ++at;
                    while (char.IsAsciiDigit(At(s, at)))
                    {
                        at++;
                    }

                    if (at == start)
                    {
                        return null;
                    }
                }
            }

            switch (At(s, at))
            {
                case '\0' when at == s.Length:
                    break;
                case 'Z' or 'z':
                    at++;
                    break;
                case var sign and ('+' or '-'):
                    if (!Number(s, at + 1, 2, out var offsetHours) || At(s, at + 3) != ':' || !Number(s, at + 4, 2, out var offsetMinutes)
                        || offsetHours > 23 || offsetMinutes > 59)
                    {
                        return null;
                    }

                    offset = (sign == '+' ? 1 : -1) * ((offsetHours * 60) + offsetMinutes);
                    at += 6;
                    break;
                default:
                    return null;
            }
        }

        // 24:00:00 is not accepted; leap seconds are clamped to :59.
        if (at != s.Length || year < 1 || month is < 1 or > 12 || day < 1 || day > DateTime.DaysInMonth(year, month)
            || hour > 23 || minute > 59 || second > 60)
        {
            return null;
        }

        var local = new DateTime(year, month, day, hour, minute, Math.Min(second, 59), DateTimeKind.Utc);
        var ticks = local.Ticks - (offset * TimeSpan.TicksPerMinute);
        return ticks is < 0 or > 3155378975990000000 // DateTime.MaxValue truncated to the second
            ? null
            : new DateTimeOffset(ticks, TimeSpan.Zero);

        static char At(ReadOnlySpan<char> s, int index) => (uint)index < (uint)s.Length ? s[index] : '\0';

        static bool Number(ReadOnlySpan<char> s, int from, int length, out int value)
        {
            value = 0;
            if (from + length > s.Length)
            {
                return false;
            }

            foreach (var c in s.Slice(from, length))
            {
                if (!char.IsAsciiDigit(c))
                {
                    return false;
                }

                value = (value * 10) + (c - '0');
            }

            return true;
        }
    }
}

/// <summary>A custom document property (see <see cref="DocumentProperties.Custom"/>).</summary>
public sealed record CustomProperty
{
    internal CustomProperty(string name, object value)
    {
        Name = name;
        Value = value;
    }

    /// <summary>The name.</summary>
    public string Name { get; }

    /// <summary>
    /// The value: a <see cref="string"/>, a <see cref="double"/> (integer types in files are read as numbers too),
    /// a <see cref="bool"/> or a <see cref="DateTimeOffset"/> in UTC (when read, or as given when set).
    /// </summary>
    public object Value { get; internal init; }
}
