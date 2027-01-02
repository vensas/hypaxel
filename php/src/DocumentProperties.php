<?php

declare(strict_types=1);

namespace Vensas\Hypaxel;

use Vensas\Hypaxel\Internal\Xml;

/**
 * The core, extended and custom document properties of a workbook, set with
 * {@see Writer::setProperties()}.
 *
 * Properties left at `null` are not written, and a workbook without properties gets no properties
 * parts at all, so its output does not change. Dates are only written when set: the writer never
 * stamps the current time, so the same input gives the same file.
 *
 *     $writer->setProperties(new DocumentProperties(
 *         title: 'Orders 2024',
 *         author: 'Finance',
 *         company: 'Example GmbH',
 *         created: new DateTimeImmutable('2024-05-01T12:00:00Z'),
 *         custom: ['Classification' => 'Internal', 'Revision' => 3],
 *     ));
 */
final readonly class DocumentProperties
{
    /**
     * @param string|null                                         $title          `dc:title`
     * @param string|null                                         $subject        `dc:subject`
     * @param string|null                                         $author         `dc:creator`
     * @param string|null                                         $keywords       `cp:keywords`
     * @param string|null                                         $description    `dc:description`, shown as comments
     * @param string|null                                         $category       `cp:category`
     * @param string|null                                         $status         `cp:contentStatus`
     * @param string|null                                         $lastModifiedBy `cp:lastModifiedBy`
     * @param \DateTimeInterface|null                             $created        `dcterms:created`, written in UTC to the second
     * @param \DateTimeInterface|null                             $modified       `dcterms:modified`, written in UTC to the second
     * @param string|null                                         $company        extended property `Company`
     * @param string|null                                         $manager        extended property `Manager`
     * @param string|null                                         $application    extended property `Application`
     * @param array<int|string, string|int|float|bool|\DateTimeInterface> $custom custom properties by name in file order: text,
     *                                                                            numbers (written as doubles), booleans and dates;
     *                                                                            names are unique, ignoring case (PHP stores a name
     *                                                                            such as `'42'` as an integer key)
     */
    public function __construct(
        public ?string $title = null,
        public ?string $subject = null,
        public ?string $author = null,
        public ?string $keywords = null,
        public ?string $description = null,
        public ?string $category = null,
        public ?string $status = null,
        public ?string $lastModifiedBy = null,
        public ?\DateTimeInterface $created = null,
        public ?\DateTimeInterface $modified = null,
        public ?string $company = null,
        public ?string $manager = null,
        public ?string $application = null,
        public array $custom = [],
    ) {}

    /**
     * A copy with the custom property added, or with the value of the one with this name (ignoring
     * case) replaced.
     */
    public function withCustom(string $name, string|int|float|bool|\DateTimeInterface $value): self
    {
        $custom = $this->custom;
        $folded = Xml::foldCase($name);
        $key = $name;
        foreach ($custom as $existing => $_) {
            if (Xml::foldCase((string) $existing) === $folded) {
                $key = (string) $existing;
                break;
            }
        }
        $custom[$key] = $value;

        return new self(
            $this->title,
            $this->subject,
            $this->author,
            $this->keywords,
            $this->description,
            $this->category,
            $this->status,
            $this->lastModifiedBy,
            $this->created,
            $this->modified,
            $this->company,
            $this->manager,
            $this->application,
            $custom,
        );
    }

    /**
     * The value of the custom property with this name, ignoring case, or `null`.
     */
    public function customValue(string $name): string|int|float|bool|\DateTimeInterface|null
    {
        $folded = Xml::foldCase($name);
        foreach ($this->custom as $existing => $value) {
            if (Xml::foldCase((string) $existing) === $folded) {
                return $value;
            }
        }

        return null;
    }

    /**
     * True if nothing is set.
     */
    public function isEmpty(): bool
    {
        foreach ([
            $this->title, $this->subject, $this->author, $this->keywords, $this->description, $this->category,
            $this->status, $this->lastModifiedBy, $this->created, $this->modified, $this->company, $this->manager,
            $this->application,
        ] as $value) {
            if ($value !== null) {
                return false;
            }
        }

        return $this->custom === [];
    }
}
