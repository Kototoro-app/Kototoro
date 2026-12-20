//! Async HTTP client using pure-Rust `rustls` TLS with bounded retries.

use anyhow::{Context, Result};
use reqwest::{Client, Response, StatusCode};
use serde::de::DeserializeOwned;
use std::time::Duration;

pub const DEFAULT_USER_AGENT: &str = "KototoroRust/0.1 (Android; Manga Reader)";

#[derive(Clone)]
pub struct HttpClient {
    client: Client,
    max_retries: usize,
}

impl HttpClient {
    pub fn new(timeout: Duration) -> Result<Self> {
        let client = Client::builder()
            .user_agent(DEFAULT_USER_AGENT)
            .timeout(timeout)
            .connect_timeout(Duration::from_secs(12))
            .build()
            .context("failed to build reqwest client")?;
        Ok(Self {
            client,
            max_retries: 2,
        })
    }

    pub async fn get_json<T: DeserializeOwned>(&self, url: &str) -> Result<T> {
        let resp = self.get_with_retry(url, None).await?;
        resp.json::<T>()
            .await
            .with_context(|| format!("failed to parse JSON from {url}"))
    }

    pub async fn get_text(&self, url: &str, referer: Option<&str>) -> Result<String> {
        let resp = self.get_with_retry(url, referer).await?;
        resp.text()
            .await
            .with_context(|| format!("failed to read text from {url}"))
    }

    pub async fn get_bytes(&self, url: &str, referer: Option<&str>) -> Result<Vec<u8>> {
        let resp = self.get_with_retry(url, referer).await?;
        Ok(resp.bytes().await?.to_vec())
    }

    async fn get_with_retry(&self, url: &str, referer: Option<&str>) -> Result<Response> {
        let mut last_err = None;
        for attempt in 0..=self.max_retries {
            let mut req = self.client.get(url);
            if let Some(r) = referer {
                req = req.header("Referer", r);
            }
            match req.send().await {
                Ok(resp) if resp.status().is_success() => return Ok(resp),
                Ok(resp)
                    if matches!(
                        resp.status(),
                        StatusCode::TOO_MANY_REQUESTS
                            | StatusCode::BAD_GATEWAY
                            | StatusCode::SERVICE_UNAVAILABLE
                            | StatusCode::GATEWAY_TIMEOUT
                    ) && attempt < self.max_retries =>
                {
                    let backoff = Duration::from_millis(350 * (attempt as u64 + 1));
                    tokio::time::sleep(backoff).await;
                    last_err = Some(anyhow::anyhow!("HTTP {} for {url}", resp.status()));
                }
                Ok(resp) => {
                    return Err(anyhow::anyhow!("HTTP {} for {url}", resp.status()));
                }
                Err(err) if attempt < self.max_retries => {
                    last_err = Some(err.into());
                    tokio::time::sleep(Duration::from_millis(300 * (attempt as u64 + 1))).await;
                }
                Err(err) => return Err(err.into()),
            }
        }
        Err(last_err.unwrap_or_else(|| anyhow::anyhow!("request failed for {url}")))
    }
}

/// Detects common Cloudflare interstitial challenge HTML responses.
pub fn is_cloudflare_challenge(status: u16, body: &str) -> bool {
    matches!(status, 403 | 503)
        && (body.contains("cf-browser-verification")
            || body.contains("challenges.cloudflare.com")
            || body.contains("__cf_chl_"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builds_http_client() {
        let client = HttpClient::new(Duration::from_secs(10));
        assert!(client.is_ok());
    }

    #[test]
    fn detects_cloudflare_challenge() {
        assert!(is_cloudflare_challenge(
            403,
            "<script src='https://challenges.cloudflare.com/turnstile'>"
        ));
        assert!(!is_cloudflare_challenge(200, "<html>manga page</html>"));
        assert!(!is_cloudflare_challenge(404, "not found"));
    }
}
