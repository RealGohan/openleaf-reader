use crate::catalog::build_agent;
use crate::models::{DictionaryEntry, OpenLeafError};
use serde::Deserialize;
use std::collections::HashMap;
use std::fs;
use std::path::Path;

/// Looks up a single English word from local offline cache first, then queries the
/// Free Dictionary API (`dictionaryapi.dev`) and persists the definition for future offline use.
pub fn lookup_word_cached(
    cache_path: &Path,
    raw_word: &str,
) -> Result<DictionaryEntry, OpenLeafError> {
    let cleaned = normalize_query_word(raw_word);
    if cleaned.is_empty() {
        return Err(OpenLeafError::InvalidInput {
            detail: "Select a valid word to define".to_string(),
        });
    }

    let mut cache: HashMap<String, DictionaryEntry> = if cache_path.exists() {
        fs::read(cache_path)
            .ok()
            .and_then(|b| serde_json::from_slice(&b).ok())
            .unwrap_or_default()
    } else {
        HashMap::new()
    };

    if let Some(mut hit) = cache.get(&cleaned).cloned() {
        hit.from_cache = true;
        return Ok(hit);
    }

    if let Some(offline) = builtin_glossary(&cleaned) {
        return Ok(offline);
    }

    let agent = build_agent();
    let candidates = candidate_stems(&cleaned);
    for cand in candidates {
        let url = format!(
            "https://api.dictionaryapi.dev/api/v2/entries/en/{}",
            urlencoding::encode(&cand)
        );
        if let Ok(resp) = agent.get(&url).call() {
            if let Ok(body) = resp.into_string() {
                if let Some(entry) = parse_dictionary_api_json(&cleaned, &body) {
                    cache.insert(cleaned.clone(), entry.clone());
                    if let Some(parent) = cache_path.parent() {
                        let _ = fs::create_dir_all(parent);
                    }
                    if let Ok(payload) = serde_json::to_vec_pretty(&cache) {
                        let _ = fs::write(cache_path, payload);
                    }
                    return Ok(entry);
                }
            }
        }
    }

    Err(OpenLeafError::NotFound {
        detail: format!("No definition found for \"{cleaned}\" (check internet connection or try its base word)"),
    })
}

fn normalize_query_word(raw: &str) -> String {
    raw.trim()
        .trim_matches(|c: char| !c.is_alphabetic() && c != '-' && c != '\'')
        .split_whitespace()
        .next()
        .unwrap_or("")
        .to_ascii_lowercase()
}

fn candidate_stems(word: &str) -> Vec<String> {
    let mut out = vec![word.to_string()];
    if word.ends_with("ies") && word.len() > 4 {
        out.push(format!("{}y", &word[..word.len() - 3]));
    } else if word.ends_with("s") && word.len() > 3 && !word.ends_with("ss") {
        out.push(word[..word.len() - 1].to_string());
    }
    if word.ends_with("ed") && word.len() > 4 {
        out.push(word[..word.len() - 2].to_string());
        out.push(word[..word.len() - 1].to_string());
    }
    if word.ends_with("ing") && word.len() > 5 {
        out.push(word[..word.len() - 3].to_string());
        out.push(format!("{}e", &word[..word.len() - 3]));
    }
    out
}

#[derive(Deserialize)]
struct ApiEntry {
    phonetic: Option<String>,
    #[serde(default)]
    phonetics: Vec<ApiPhonetic>,
    #[serde(default)]
    meanings: Vec<ApiMeaning>,
}

#[derive(Deserialize)]
struct ApiPhonetic {
    text: Option<String>,
}

#[derive(Deserialize)]
struct ApiMeaning {
    #[serde(rename = "partOfSpeech")]
    part_of_speech: Option<String>,
    #[serde(default)]
    definitions: Vec<ApiDefinition>,
}

#[derive(Deserialize)]
struct ApiDefinition {
    definition: String,
}

fn parse_dictionary_api_json(query_word: &str, body: &str) -> Option<DictionaryEntry> {
    let entries: Vec<ApiEntry> = serde_json::from_str(body).ok()?;
    let first = entries.into_iter().next()?;
    let phonetic = first
        .phonetic
        .filter(|s| !s.trim().is_empty())
        .or_else(|| first.phonetics.into_iter().find_map(|p| p.text.filter(|s| !s.trim().is_empty())));

    let mut pos = String::new();
    let mut defs = Vec::new();
    for meaning in first.meanings {
        if pos.is_empty() {
            pos = meaning.part_of_speech.unwrap_or_default();
        }
        for d in meaning.definitions {
            let clean = d.definition.trim().to_string();
            if !clean.is_empty() {
                defs.push(clean);
            }
            if defs.len() >= 5 {
                break;
            }
        }
        if defs.len() >= 5 {
            break;
        }
    }
    if defs.is_empty() {
        return None;
    }

    Some(DictionaryEntry {
        word: query_word.to_string(),
        phonetic,
        part_of_speech: if pos.is_empty() { "word".to_string() } else { pos },
        definitions: defs,
        from_cache: false,
    })
}

fn builtin_glossary(word: &str) -> Option<DictionaryEntry> {
    let (pos, def) = match word {
        "epilogue" => ("noun", "A section at the end of a book or play serving as a comment on or conclusion to what happened."),
        "prologue" => ("noun", "A separate introductory section of a literary or musical work."),
        "mangaka" => ("noun", "A creator of manga (Japanese comics or graphic novels)."),
        "tankobon" => ("noun", "A single-volume paperback book, especially collecting serialized manga chapters."),
        "manhwa" => ("noun", "Korean comics and print/digital sequential art."),
        "manhua" => ("noun", "Chinese-language comics and sequential art."),
        _ => return None,
    };
    Some(DictionaryEntry {
        word: word.to_string(),
        phonetic: None,
        part_of_speech: pos.to_string(),
        definitions: vec![def.to_string()],
        from_cache: true,
    })
}
