"""Read openly served original exam files, with bounded document parsing."""
import io
import re
from pathlib import PurePosixPath
from urllib.parse import urljoin, urlsplit
from xml.etree import ElementTree
from zipfile import ZipFile

import fitz

FILE_EXTENSIONS = {".pdf", ".docx"}
FILE_LIMIT = 12_000_000
TEXT_LIMIT = 500_000
WORD_PREFIX = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"
MATH_PREFIX = "{http://schemas.openxmlformats.org/officeDocument/2006/math}"


def file_url(url, hosts):
    target = urlsplit(url)
    return (target.scheme == "https" and target.netloc in hosts
            and PurePosixPath(target.path).suffix.lower() in FILE_EXTENSIONS)


def attachment_urls(page_url, soup, hosts):
    files = {}
    for link in soup.select("a[href]"):
        url = urljoin(page_url, link["href"])
        if file_url(url, hosts):
            label = link.get_text(" ", strip=True)
            files[url] = bool(re.search(r"答案|解析|评分标准|answer|solution", label + " " + urlsplit(url).path, re.I))
    return sorted(files.items(), key=lambda item: item[1])[:4]


def document_text(body):
    if body.startswith(b"%PDF-"):
        with fitz.open(stream=body, filetype="pdf") as doc:
            if doc.needs_pass or not 0 < len(doc) <= 40:
                raise ValueError("unsupported_pdf")
            pages = []
            size = 0
            for page in doc:
                # Keep the PDF content-stream block order.  With sort=True two
                # facing pages (or columns) are interleaved by y coordinate and
                # question numbers jump between pages.
                blocks = []
                for block in page.get_text("blocks", sort=False):
                    text = (block[4] or "").strip()
                    if text and not text.startswith("<image:"):
                        blocks.append(text)
                value = "\n".join(blocks)
                size += len(value)
                if size > TEXT_LIMIT:
                    raise ValueError("document_text_too_large")
                pages.append(value)
        return "\n".join(pages)
    if body.startswith(b"PK\x03\x04"):
        with ZipFile(io.BytesIO(body)) as doc:
            entry = doc.getinfo("word/document.xml")
            if entry.file_size > 4 * TEXT_LIMIT:
                raise ValueError("document_xml_too_large")
            xml = doc.read(entry)
            if b"<!DOCTYPE" in xml or b"<!ENTITY" in xml:
                raise ValueError("unsupported_document_xml")
            root = ElementTree.fromstring(xml)
        # Preserve paragraph boundaries and the original order of table cells.
        # Flag visual objects or structured formulas that cannot be flattened safely.
        paragraphs = []
        for paragraph in root.iter(WORD_PREFIX + "p"):
            segments = []
            for node in paragraph.iter():
                if node.tag in (WORD_PREFIX + "drawing", WORD_PREFIX + "pict", MATH_PREFIX + "oMath"):
                    segments.append("�")
                elif node.tag == WORD_PREFIX + "t":
                    segments.append(node.text or "")
                elif node.tag in (WORD_PREFIX + "tab", WORD_PREFIX + "br"):
                    segments.append(" ")
            paragraphs.append("".join(segments))
        return "\n".join(paragraphs)
    raise ValueError("unsupported_document")
