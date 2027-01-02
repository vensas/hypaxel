<?php

declare(strict_types=1);

namespace Vensas\Hypaxel\Tests;

use PhpOffice\PhpSpreadsheet\Document\Properties;
use PHPUnit\Framework\Attributes\DataProvider;
use Vensas\Hypaxel\DocumentProperties;
use Vensas\Hypaxel\Exception\InvalidArgumentException;
use Vensas\Hypaxel\Exception\WriterStateException;
use Vensas\Hypaxel\Tests\Support\XlsxTestCase;
use Vensas\Hypaxel\Writer;

final class PropertiesTest extends XlsxTestCase
{
    private const DECLARATION = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private const FMTID = 'fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}"';

    public function testOutputWithoutPropertiesIsUnchanged(): void
    {
        $plain = $this->write(null);
        self::assertSame($plain, $this->write(new DocumentProperties()));
        self::assertSame([], \array_values(\array_filter($this->partNames($plain), static fn(string $n): bool => \str_starts_with($n, 'docProps/'))));
        self::assertStringNotContainsString('docProps', $this->part($plain, '[Content_Types].xml'));
        self::assertSame(
            self::DECLARATION . '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>',
            $this->part($plain, '_rels/.rels'),
        );
        self::assertTrue((new DocumentProperties())->isEmpty());
        self::assertFalse((new DocumentProperties(title: ''))->isEmpty());
        self::assertFalse((new DocumentProperties(custom: ['a' => 1]))->isEmpty());
    }

    public function testWritesTheSameXmlAsTheRustCore(): void
    {
        $bytes = $this->write(self::full());

        self::assertSame(
            ['xl/worksheets/sheet1.xml', 'xl/styles.xml', 'xl/workbook.xml', 'xl/_rels/workbook.xml.rels', 'docProps/core.xml', 'docProps/app.xml', 'docProps/custom.xml', '[Content_Types].xml', '_rels/.rels'],
            $this->partNames($bytes),
        );
        self::assertSame(
            self::DECLARATION . '<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:dcmitype="http://purl.org/dc/dcmitype/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">'
            . '<dc:title>Quarterly &lt;orders&gt; &amp; &quot;more&quot;</dc:title><dc:subject>Subject</dc:subject><dc:creator>Author</dc:creator>'
            . '<cp:keywords>a; b</cp:keywords><dc:description>  line one&#10;line two&#13;&#10;</dc:description><cp:lastModifiedBy>Editor</cp:lastModifiedBy>'
            . '<cp:category>Category</cp:category><cp:contentStatus>Final</cp:contentStatus>'
            . '<dcterms:created xsi:type="dcterms:W3CDTF">2024-05-01T12:00:00Z</dcterms:created><dcterms:modified xsi:type="dcterms:W3CDTF">2024-05-02T08:30:15Z</dcterms:modified>'
            . '</cp:coreProperties>',
            $this->part($bytes, 'docProps/core.xml'),
        );
        self::assertSame(
            self::DECLARATION . '<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">'
            . '<Application>Report service</Application><Manager>Manager</Manager><Company>Company</Company></Properties>',
            $this->part($bytes, 'docProps/app.xml'),
        );
        $f = self::FMTID;
        self::assertSame(
            self::DECLARATION . '<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/custom-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">'
            . "<property {$f} pid=\"2\" name=\"Text\"><vt:lpwstr>value _x0041_ \u{1F600}</vt:lpwstr></property>"
            . "<property {$f} pid=\"3\" name=\"Number\"><vt:r8>-1.5e-7</vt:r8></property>"
            . "<property {$f} pid=\"4\" name=\"Integer\"><vt:r8>42</vt:r8></property>"
            . "<property {$f} pid=\"5\" name=\"Yes\"><vt:bool>true</vt:bool></property>"
            . "<property {$f} pid=\"6\" name=\"No\"><vt:bool>false</vt:bool></property>"
            . "<property {$f} pid=\"7\" name=\"When\"><vt:filetime>1900-01-01T00:00:00Z</vt:filetime></property>"
            . "<property {$f} pid=\"8\" name=\"Name with &quot;quotes&quot; &amp; &lt;brackets&gt;&#9;and tab\"><vt:lpwstr>x'y&gt;z&#13;</vt:lpwstr></property>"
            . '</Properties>',
            $this->part($bytes, 'docProps/custom.xml'),
        );
        self::assertStringEndsWith(
            '<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>'
            . '<Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>'
            . '<Override PartName="/docProps/custom.xml" ContentType="application/vnd.openxmlformats-officedocument.custom-properties+xml"/></Types>',
            $this->part($bytes, '[Content_Types].xml'),
        );
        self::assertSame(
            self::DECLARATION . '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
            . '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>'
            . '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>'
            . '<Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>'
            . '<Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/custom-properties" Target="docProps/custom.xml"/>'
            . '</Relationships>',
            $this->part($bytes, '_rels/.rels'),
        );
    }

    public function testPropertiesReadBackWithPhpSpreadsheet(): void
    {
        $bytes = $this->write(self::full());
        $workbook = $this->load($bytes);
        $p = $workbook->getProperties();

        self::assertSame('Quarterly <orders> & "more"', $p->getTitle());
        self::assertSame('Subject', $p->getSubject());
        self::assertSame('Author', $p->getCreator());
        self::assertSame('a; b', $p->getKeywords());
        self::assertSame("  line one\nline two\r\n", $p->getDescription());
        self::assertSame('Category', $p->getCategory());
        self::assertSame('Editor', $p->getLastModifiedBy());
        self::assertSame('Company', $p->getCompany());
        self::assertSame('Manager', $p->getManager());
        self::assertEquals(1_714_564_800, $p->getCreated());
        self::assertEquals(1_714_638_615, $p->getModified());
        self::assertSame(['Text', 'Number', 'Integer', 'Yes', 'No', 'When', "Name with \"quotes\" & <brackets>\tand tab"], $p->getCustomProperties());
        self::assertSame("value _x0041_ \u{1F600}", $p->getCustomPropertyValue('Text'));
        self::assertSame(-1.5e-7, $p->getCustomPropertyValue('Number'));
        self::assertEquals(42, $p->getCustomPropertyValue('Integer'));
        self::assertTrue($p->getCustomPropertyValue('Yes'));
        self::assertFalse($p->getCustomPropertyValue('No'));
        self::assertSame(Properties::PROPERTY_TYPE_DATE, $p->getCustomPropertyType('When'));
        self::assertSame("x'y>z\r", $p->getCustomPropertyValue("Name with \"quotes\" & <brackets>\tand tab"));
        self::assertSame([['a', 1]], self::values($workbook->getSheet(0)));
    }

    public function testOnlyThePartsInUseAreWritten(): void
    {
        $cases = [
            'core' => [new DocumentProperties(title: 't'), ['docProps/core.xml']],
            'dates only' => [new DocumentProperties(created: new \DateTimeImmutable('2024-05-01T12:00:00Z')), ['docProps/core.xml']],
            'extended' => [new DocumentProperties(company: 'c'), ['docProps/app.xml']],
            'custom' => [(new DocumentProperties())->withCustom('k', 'v'), ['docProps/custom.xml']],
            'extended and custom' => [new DocumentProperties(manager: 'm', custom: ['k' => 1]), ['docProps/app.xml', 'docProps/custom.xml']],
        ];
        foreach ($cases as $label => [$properties, $expected]) {
            $bytes = $this->write($properties);
            $parts = \array_values(\array_filter($this->partNames($bytes), static fn(string $n): bool => \str_starts_with($n, 'docProps/')));
            self::assertSame($expected, $parts, $label);
            $rels = $this->part($bytes, '_rels/.rels');
            foreach ($expected as $i => $part) {
                self::assertStringContainsString('<Relationship Id="rId' . ($i + 2) . '" Type="', $rels, $label);
                self::assertStringContainsString('Target="' . $part . '"/>', $rels, $label);
                self::assertStringContainsString('<Override PartName="/' . $part . '"', $this->part($bytes, '[Content_Types].xml'), $label);
            }
            self::assertStringNotContainsString('rId' . (\count($expected) + 2), $rels, $label);
        }
    }

    public function testTheSamePropertiesGiveTheSameBytes(): void
    {
        $properties = self::full();
        self::assertSame($this->write($properties), $this->write($properties));
        $later = new DocumentProperties(title: $properties->title, created: new \DateTimeImmutable('2024-05-01T12:00:01Z'));
        $earlier = new DocumentProperties(title: $properties->title, created: new \DateTimeImmutable('2024-05-01T12:00:00Z'));
        self::assertNotSame($this->write($earlier), $this->write($later));
    }

    public function testDatesAreWrittenInUtcToTheSecond(): void
    {
        $properties = new DocumentProperties(
            created: new \DateTimeImmutable('2024-05-01T14:00:00.750+02:00'),
            modified: new \DateTime('1969-12-31 23:59:59.5', new \DateTimeZone('UTC')),
            custom: [
                'first' => new \DateTimeImmutable('0001-01-01T00:00:00Z'),
                'last' => new \DateTimeImmutable('9999-12-31T23:59:59Z'),
                'local' => new \DateTimeImmutable('2024-01-01 00:30', new \DateTimeZone('Europe/Berlin')),
            ],
        );
        $bytes = $this->write($properties);
        $core = $this->part($bytes, 'docProps/core.xml');
        self::assertStringContainsString('>2024-05-01T12:00:00Z</dcterms:created>', $core);
        self::assertStringContainsString('>1969-12-31T23:59:59Z</dcterms:modified>', $core);
        $custom = $this->part($bytes, 'docProps/custom.xml');
        self::assertStringContainsString('<vt:filetime>0001-01-01T00:00:00Z</vt:filetime>', $custom);
        self::assertStringContainsString('<vt:filetime>9999-12-31T23:59:59Z</vt:filetime>', $custom);
        self::assertStringContainsString('<vt:filetime>2023-12-31T23:30:00Z</vt:filetime>', $custom);
    }

    public function testTheValuesAreCopiedWhenSet(): void
    {
        $created = new \DateTime('2024-05-01T12:00:00Z');
        $writer = Writer::inMemory();
        $writer->setProperties(new DocumentProperties(created: $created));
        $created->modify('+1 day');
        $bytes = $writer->finish();
        self::assertStringContainsString('>2024-05-01T12:00:00Z</dcterms:created>', $this->part($bytes, 'docProps/core.xml'));
    }

    public function testALaterCallReplacesTheProperties(): void
    {
        $writer = Writer::inMemory();
        $writer->setProperties(new DocumentProperties(title: 'first', custom: ['k' => 'v']));
        $writer->addWorksheet('Data')->writeRow(['a']);
        $writer->setProperties(new DocumentProperties(author: 'second'));
        $bytes = $writer->finish();
        $core = $this->part($bytes, 'docProps/core.xml');
        self::assertStringNotContainsString('dc:title', $core);
        self::assertStringContainsString('<dc:creator>second</dc:creator>', $core);
        self::assertNotContains('docProps/custom.xml', $this->partNames($bytes));

        $writer = Writer::inMemory();
        $writer->setProperties(new DocumentProperties(title: 'first'));
        $writer->setProperties(new DocumentProperties());
        self::assertSame($this->write(null, 'a'), $this->fill($writer, 'a'));
    }

    public function testCustomReplacesANameIgnoringCase(): void
    {
        $properties = (new DocumentProperties(title: 't'))->withCustom('Rev', 1)->withCustom('Other', 'x')->withCustom('REV', 2);
        self::assertSame(['Rev' => 2, 'Other' => 'x'], $properties->custom);
        self::assertSame(2, $properties->customValue('rev'));
        self::assertNull($properties->customValue('missing'));
        self::assertSame('t', $properties->title);
    }

    /**
     * @return iterable<string, array{DocumentProperties}>
     */
    public static function invalidProperties(): iterable
    {
        yield 'control character' => [new DocumentProperties(title: "bell\u{7}")];
        yield 'nul in extended' => [new DocumentProperties(company: "a\0b")];
        yield 'non character' => [new DocumentProperties(keywords: "\u{FFFE}")];
        yield 'invalid utf-8' => [new DocumentProperties(author: "caf\xE9")];
        yield 'empty name' => [new DocumentProperties(custom: ['' => 1])];
        yield 'long name' => [new DocumentProperties(custom: [\str_repeat('é', 256) => 1])];
        yield 'control character in name' => [new DocumentProperties(custom: ["a\u{1}" => 1])];
        yield 'repeated name' => [new DocumentProperties(custom: ['Ärger' => true, 'äRGER' => false])];
        yield 'control character in value' => [new DocumentProperties(custom: ['n' => "\u{1F}"])];
        yield 'infinite number' => [new DocumentProperties(custom: ['n' => \INF])];
        yield 'nan' => [new DocumentProperties(custom: ['n' => \NAN])];
        /** @phpstan-ignore argument.type (deliberately not a supported value) */
        yield 'unsupported value' => [new DocumentProperties(custom: ['n' => [1]])];
        yield 'year 10000' => [new DocumentProperties(modified: new \DateTimeImmutable('@253402300800'))];
        yield 'year 0' => [new DocumentProperties(custom: ['d' => new \DateTimeImmutable('@-62135596801')])];
    }

    #[DataProvider('invalidProperties')]
    public function testInvalidPropertiesAreRejectedWhenSet(DocumentProperties $properties): void
    {
        $writer = Writer::inMemory();
        try {
            $writer->setProperties($properties);
            self::fail('Expected an InvalidArgumentException');
        } catch (InvalidArgumentException) {
        }
        // The writer is still usable and writes no properties.
        self::assertSame($this->write(null, 'a'), $this->fill($writer, 'a'));
    }

    public function testAcceptsTheLimits(): void
    {
        $bytes = $this->write(new DocumentProperties(title: "tab\tand\nnew line\r", custom: [\str_repeat('é', 255) => 1.5, '42' => 'numeric name']));
        $custom = $this->part($bytes, 'docProps/custom.xml');
        self::assertStringContainsString('name="' . \str_repeat('é', 255) . '"><vt:r8>1.5</vt:r8>', $custom);
        self::assertStringContainsString('pid="3" name="42"><vt:lpwstr>numeric name</vt:lpwstr>', $custom);
        self::assertStringContainsString('<dc:title>tab&#9;and&#10;new line&#13;</dc:title>', $this->part($bytes, 'docProps/core.xml'));
    }

    public function testCannotSetPropertiesAfterFinish(): void
    {
        $writer = Writer::inMemory();
        $writer->finish();
        $this->expectException(WriterStateException::class);
        $writer->setProperties(new DocumentProperties(title: 't'));
    }

    private static function full(): DocumentProperties
    {
        return new DocumentProperties(
            title: 'Quarterly <orders> & "more"',
            subject: 'Subject',
            author: 'Author',
            keywords: 'a; b',
            description: "  line one\nline two\r\n",
            category: 'Category',
            status: 'Final',
            lastModifiedBy: 'Editor',
            created: new \DateTimeImmutable('2024-05-01T12:00:00Z'),
            modified: new \DateTimeImmutable('2024-05-02T08:30:15Z'),
            company: 'Company',
            manager: 'Manager',
            application: 'Report service',
            custom: [
                'Text' => "value _x0041_ \u{1F600}",
                'Number' => -1.5e-7,
                'Integer' => 42,
                'Yes' => true,
                'No' => false,
                'When' => new \DateTimeImmutable('1900-01-01T00:00:00Z'),
                "Name with \"quotes\" & <brackets>\tand tab" => "x'y>z\r",
            ],
        );
    }

    private function write(?DocumentProperties $properties, string|int $cell = 1): string
    {
        $writer = Writer::inMemory();
        if ($properties !== null) {
            $writer->setProperties($properties);
        }

        return $this->fill($writer, $cell);
    }

    private function fill(Writer $writer, string|int $cell): string
    {
        $writer->addWorksheet('Data')->writeRow(['a', $cell]);

        return $writer->finish();
    }
}
