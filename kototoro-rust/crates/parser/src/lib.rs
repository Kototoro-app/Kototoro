//! HTML selector utilities and ComicInfo.xml metadata parser.

use quick_xml::events::Event;
use quick_xml::Reader;
use scraper::{Html, Selector};

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct ComicInfo {
    pub title: Option<String>,
    pub series: Option<String>,
    pub number: Option<String>,
    pub volume: Option<i32>,
    pub summary: Option<String>,
    pub writer: Option<String>,
    pub genre: Option<String>,
    pub manga: Option<String>,
}

/// Parses ComicInfo.xml commonly embedded in CBZ/ZIP manga archives.
pub fn parse_comic_info_xml(xml: &str) -> Option<ComicInfo> {
    let mut reader = Reader::from_str(xml);
    reader.config_mut().trim_text(true);
    let mut info = ComicInfo::default();
    let mut current_tag: Option<String> = None;
    let mut seen_root = false;

    loop {
        match reader.read_event() {
            Ok(Event::Start(e)) => {
                let name = String::from_utf8_lossy(e.name().as_ref()).to_string();
                if name == "ComicInfo" {
                    seen_root = true;
                } else {
                    current_tag = Some(name);
                }
            }
            Ok(Event::Text(t)) => {
                if let Some(tag) = current_tag.as_deref() {
                    let val = String::from_utf8_lossy(t.as_ref()).trim().to_string();
                    if !val.is_empty() {
                        match tag {
                            "Title" => info.title = Some(val),
                            "Series" => info.series = Some(val),
                            "Number" => info.number = Some(val),
                            "Volume" => info.volume = val.parse().ok(),
                            "Summary" => info.summary = Some(val),
                            "Writer" => info.writer = Some(val),
                            "Genre" => info.genre = Some(val),
                            "Manga" => info.manga = Some(val),
                            _ => {}
                        }
                    }
                }
            }
            Ok(Event::End(_)) => current_tag = None,
            Ok(Event::Eof) => break,
            Ok(_) => {}
            Err(_) => return None,
        }
    }

    if seen_root {
        Some(info)
    } else {
        None
    }
}

/// Extracts trimmed text from the first element matching a CSS selector.
pub fn select_text(html: &str, css: &str) -> Option<String> {
    let doc = Html::parse_document(html);
    let selector = Selector::parse(css).ok()?;
    let el = doc.select(&selector).next()?;
    let text = el.text().collect::<Vec<_>>().join(" ").trim().to_string();
    if text.is_empty() {
        None
    } else {
        Some(text)
    }
}

/// Extracts attribute values from all elements matching a CSS selector.
pub fn select_attrs(html: &str, css: &str, attr: &str) -> Vec<String> {
    let doc = Html::parse_document(html);
    let Ok(selector) = Selector::parse(css) else {
        return Vec::new();
    };
    doc.select(&selector)
        .filter_map(|el| el.value().attr(attr).map(ToString::to_string))
        .collect()
}

/// Strips HTML tags and normalizes whitespace.
pub fn strip_html(html: &str) -> String {
    let doc = Html::parse_fragment(html);
    doc.root_element()
        .text()
        .collect::<Vec<_>>()
        .join(" ")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_comic_info_xml() {
        let xml = r#"<?xml version="1.0"?>
        <ComicInfo>
          <Series>Berserk</Series>
          <Title>The Black Swordsman</Title>
          <Number>1</Number>
          <Volume>1</Volume>
          <Writer>Kentaro Miura</Writer>
          <Genre>Dark Fantasy, Action</Genre>
        </ComicInfo>"#;
        let info = parse_comic_info_xml(xml).unwrap();
        assert_eq!(info.series.as_deref(), Some("Berserk"));
        assert_eq!(info.volume, Some(1));
        assert_eq!(info.writer.as_deref(), Some("Kentaro Miura"));
    }

    #[test]
    fn html_selectors_and_strip() {
        let html =
            r#"<div class="manga"><h1>Vinland Saga</h1><img src="https://img/1.jpg"/></div>"#;
        assert_eq!(select_text(html, "h1").as_deref(), Some("Vinland Saga"));
        assert_eq!(select_attrs(html, "img", "src"), vec!["https://img/1.jpg"]);
        assert_eq!(strip_html("<p>Hello <b>world</b>!</p>"), "Hello world !");
    }
}
