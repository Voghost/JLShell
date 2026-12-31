//! Delegate certificate and handshake checks to the platform. A self-signed leaf may be
//! proposed as an anchor only for this handshake. The Java callback verifies its signature,
//! lifetime and explicit user approval of its SHA-256 fingerprint before NLA can begin.
use crate::Trust;
use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::crypto::CryptoProvider;
use rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use rustls::{CertificateError, ClientConfig, DigitallySignedStruct, Error, SignatureScheme};
use rustls_platform_verifier::Verifier;
use std::sync::Arc;

#[derive(Debug)]
struct SessionTrust {
    platform: Verifier,
    provider: Arc<CryptoProvider>,
    confirm: Trust,
}

pub fn config(confirm: Trust) -> Result<ClientConfig, Error> {
    // ring builds on the supported desktop targets without a separate CMake dependency.
    #[allow(deprecated)]
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    let builder = ClientConfig::builder_with_provider(provider.clone())
        .with_safe_default_protocol_versions()?;
    let verifier = SessionTrust {
        platform: Verifier::new(provider.clone())?,
        provider,
        confirm,
    };
    Ok(builder
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(verifier))
        .with_no_client_auth())
}

impl ServerCertVerifier for SessionTrust {
    fn verify_server_cert(
        &self,
        leaf: &CertificateDer<'_>,
        chain: &[CertificateDer<'_>],
        name: &ServerName,
        ocsp: &[u8],
        now: UnixTime,
    ) -> Result<ServerCertVerified, Error> {
        let result = self
            .platform
            .verify_server_cert(leaf, chain, name, ocsp, now);
        let untrusted = match &result {
            Err(Error::InvalidCertificate(CertificateError::UnknownIssuer)) => true,
            // rustls-platform-verifier maps Apple's errSecNotTrusted to Other and
            // appends the OSStatus. Do not depend on the localized message.
            #[cfg(target_os = "macos")]
            Err(Error::InvalidCertificate(CertificateError::Other(error))) => {
                error.0.to_string().ends_with(": -67843")
            }
            _ => false,
        };
        if !untrusted || !chain.is_empty() || leaf.len() > 65536 {
            return result;
        }
        let scoped =
            Verifier::new_with_extra_roots([leaf.clone().into_owned()], self.provider.clone())?;
        let verified = scoped.verify_server_cert(leaf, chain, name, ocsp, now)?;
        if (self.confirm)(leaf.as_ptr(), leaf.len() as i32) == 1 {
            Ok(verified)
        } else {
            result
        }
    }

    fn verify_tls12_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        signature: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, Error> {
        self.platform
            .verify_tls12_signature(message, cert, signature)
    }

    fn verify_tls13_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        signature: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, Error> {
        self.platform
            .verify_tls13_signature(message, cert, signature)
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.platform.supported_verify_schemes()
    }
}
