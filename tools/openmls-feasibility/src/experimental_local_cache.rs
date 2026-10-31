//! Disposable local-history envelope shared by experimental MLS sends and receives.
//! A host-supplied, high-entropy per-device key must be protected outside this crate. The
//! encrypted database and this envelope do not provide rollback detection or secure deletion.

use openmls::prelude::{AeadType, OpenMlsCrypto, OpenMlsRand};
use openmls_rust_crypto::RustCrypto;

pub(crate) const MAX_CONTENT: usize = 64 * 1024;
pub(crate) const NONCE_SIZE: usize = 12;
pub(crate) const TAG_SIZE: usize = 16;
pub(crate) const SEALED_MIN_LEN: usize = NONCE_SIZE + TAG_SIZE + 1;

#[derive(Debug, PartialEq, Eq)]
pub(crate) enum CacheError {
    Corrupt,
    CryptoFailed,
}

#[derive(Clone, Copy)]
pub(crate) enum Direction {
    Sent,
    Received,
}

impl Direction {
    fn domain(self) -> &'static [u8] {
        match self {
            Self::Sent => b"metochat-experimental-sent-cache-v1\0",
            Self::Received => b"metochat-experimental-received-cache-v1\0",
        }
    }
}

pub(crate) fn associated_data(
    direction: Direction,
    group_id: &[u8],
    conversation_id: &[u8; 16],
    client_id: &[u8; 16],
    epoch: u64,
    sender_credential: &[u8],
    signature_key: &[u8],
    wire: &[u8],
) -> Vec<u8> {
    let mut aad = direction.domain().to_vec();
    let epoch_bytes = epoch.to_be_bytes();
    for part in [
        group_id, conversation_id.as_slice(), client_id.as_slice(), epoch_bytes.as_slice(),
        sender_credential, signature_key, wire,
    ] {
        aad.extend_from_slice(&(part.len() as u32).to_be_bytes());
        aad.extend_from_slice(part);
    }
    aad
}

pub(crate) fn seal(
    crypto: &RustCrypto,
    key: &[u8; 32],
    aad: &[u8],
    content: &[u8],
) -> Result<Vec<u8>, CacheError> {
    if key == &[0; 32] || content.is_empty() || content.len() > MAX_CONTENT {
        return Err(CacheError::Corrupt);
    }
    let nonce = crypto.random_vec(NONCE_SIZE).map_err(|_| CacheError::CryptoFailed)?;
    let ciphertext = crypto.aead_encrypt(AeadType::Aes256Gcm, key, content, &nonce, aad)
        .map_err(|_| CacheError::CryptoFailed)?;
    let mut sealed = Vec::with_capacity(NONCE_SIZE + ciphertext.len());
    sealed.extend_from_slice(&nonce);
    sealed.extend_from_slice(&ciphertext);
    Ok(sealed)
}

pub(crate) fn open(
    crypto: &RustCrypto,
    key: &[u8; 32],
    aad: &[u8],
    sealed: &[u8],
) -> Result<Vec<u8>, CacheError> {
    if key == &[0; 32] || sealed.len() < SEALED_MIN_LEN
        || sealed.len() > MAX_CONTENT + NONCE_SIZE + TAG_SIZE
    {
        return Err(CacheError::Corrupt);
    }
    let content = crypto.aead_decrypt(
        AeadType::Aes256Gcm, key, &sealed[NONCE_SIZE..], &sealed[..NONCE_SIZE], aad,
    ).map_err(|_| CacheError::CryptoFailed)?;
    if content.is_empty() || content.len() > MAX_CONTENT {
        return Err(CacheError::Corrupt);
    }
    Ok(content)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sealed_history_is_bound_to_direction_and_original_ciphertext() {
        let crypto = RustCrypto::default();
        let key = [0x42; 32];
        let group = b"group";
        let conversation = [0x11; 16];
        let client = [0x22; 16];
        let aad = associated_data(
            Direction::Sent, group, &conversation, &client, 7,
            b"alice/device-1", b"public-key", b"mls-ciphertext",
        );
        let sealed = seal(&crypto, &key, &aad, b"private").unwrap();
        assert_eq!(open(&crypto, &key, &aad, &sealed).unwrap().as_slice(), b"private");
        let received_aad = associated_data(
            Direction::Received, group, &conversation, &client, 7,
            b"alice/device-1", b"public-key", b"mls-ciphertext",
        );
        assert_eq!(open(&crypto, &key, &received_aad, &sealed), Err(CacheError::CryptoFailed));
        let wrong_wire = associated_data(
            Direction::Sent, group, &conversation, &client, 7,
            b"alice/device-1", b"public-key", b"different-ciphertext",
        );
        assert_eq!(open(&crypto, &key, &wrong_wire, &sealed), Err(CacheError::CryptoFailed));
    }
}
