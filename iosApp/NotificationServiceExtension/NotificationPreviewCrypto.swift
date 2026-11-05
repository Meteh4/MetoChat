import CryptoKit
import Foundation

/// APNs supplies ciphertext + routing metadata, never plaintext or a media key. Independently
/// reproduce the existing Kotlin wire format; any missing pin, mismatch or corruption returns nil.
enum NotificationPreviewCrypto {
    struct Wire: Decodable {
        let recipient_id: String
        let client_id: String
        let ciphertext: String
        let nonce: String
        let sender_key_id: String
        let signature: String?
        let group_epoch: Int?
    }

    struct FileKey: Decodable {
        let key: String
        let noncePrefix: String
        let chunkSizeBytes: Int
    }

    struct Photo {
        let path: String
        let key: FileKey
        let size: Int
    }

    struct Preview {
        let text: String
        let photo: Photo?
    }

    static func decode(_ data: [String: Any], routing: [AnyHashable: Any],
                       snapshot: NotificationSnapshotStore.Snapshot) -> Preview? {
        guard (routing["type"] as? String) == "message" || (routing["type"] as? String) == "mention",
              let senderId = routing["sender_id"] as? String, !senderId.isEmpty,
              let conversationId = routing["conversation_id"] as? String, !conversationId.isEmpty,
              let kind = routing["message_kind"] as? String,
              let conversationKind = routing["conversation_kind"] as? String,
              JSONSerialization.isValidJSONObject(data),
              let bytes = try? JSONSerialization.data(withJSONObject: data), bytes.count <= 4096,
              let wire = try? JSONDecoder().decode(Wire.self, from: bytes),
              wire.recipient_id == snapshot.userId, !wire.client_id.isEmpty,
              let nonce = base64(wire.nonce), nonce.count == 12,
              let sealed = base64(wire.ciphertext), sealed.count > 16 else { return nil }

        let plain: Data?
        if conversationKind == "group", let epoch = wire.group_epoch, epoch > 0 {
            plain = openGroup(wire, groupId: conversationId, senderId: senderId,
                              epoch: epoch, nonce: nonce, sealed: sealed, snapshot: snapshot)
        } else if conversationKind == "direct", wire.group_epoch == nil, wire.signature == nil {
            plain = openDirect(wire, conversationId: conversationId, senderId: senderId,
                               nonce: nonce, sealed: sealed, snapshot: snapshot)
        } else { return nil }

        // Only bound v2 envelopes may be shown on the lock screen. v1/raw text has no chat/client
        // binding, so even if it opens in the timeline it stays a generic push here.
        guard let plain, plain.first == 2,
              let payload = try? JSONSerialization.jsonObject(with: Data(plain.dropFirst())) as? [String: Any],
              payload["conversationId"] as? String == conversationId,
              payload["clientId"] as? String == wire.client_id,
              let content = payload["content"] as? [String: Any],
              let type = content["type"] as? String else { return nil }

        func isType(_ name: String) -> Bool { type == name || type.hasSuffix(".\(name)") }
        let caption = content["caption"] as? String
        switch kind {
        case "text" where isType("Text"):
            guard let body = content["body"] as? String, let text = cleaned(body) else { return nil }
            return Preview(text: text, photo: nil)
        case "image" where isType("Image"):
            guard let photo = photo(content["image"]) else { return nil }
            return Preview(text: cleaned(caption ?? "") ?? "📷 Photo", photo: photo)
        case "multi_image" where isType("MultiImage"):
            guard let images = content["images"] as? [Any], let first = images.first,
                  let photo = photo(first) else { return nil }
            return Preview(text: cleaned(caption ?? "") ?? "📷 Photos", photo: photo)
        case "video" where isType("Video"):
            return Preview(text: cleaned(caption ?? "") ?? "🎬 Video", photo: nil)
        case "audio" where isType("Audio"):
            return Preview(text: "🎤 Voice message", photo: nil)
        case "audio_file" where isType("AudioFile"):
            return Preview(text: cleaned(caption ?? "") ?? "🎵 Audio file", photo: nil)
        case "document" where isType("Document"):
            return Preview(text: cleaned(caption ?? "") ?? "📎 Document", photo: nil)
        case "location" where isType("Location"):
            return Preview(text: cleaned(content["label"] as? String ?? "") ?? "📍 Location", photo: nil)
        case "sticker" where isType("Sticker"):
            return Preview(text: "Sticker", photo: nil)
        case "poll" where isType("Poll"):
            let poll = content["poll"] as? [String: Any]
            return Preview(text: cleaned(poll?["question"] as? String ?? "") ?? "Poll", photo: nil)
        default:
            return nil
        }
    }

    private static func photo(_ raw: Any?) -> Photo? {
        guard let image = raw as? [String: Any], let source = image["source"] as? [String: Any],
              let type = source["type"] as? String,
              type == "Remote" || type.hasSuffix(".Remote"),
              let path = source["path"] as? String, !path.isEmpty,
              let rawKey = source["key"], JSONSerialization.isValidJSONObject(rawKey),
              let keyData = try? JSONSerialization.data(withJSONObject: rawKey),
              let key = try? JSONDecoder().decode(FileKey.self, from: keyData),
              let size = (source["sizeBytes"] ?? image["sizeBytes"]) as? Int,
              (1...5 * 1024 * 1024).contains(size),
              (64 * 1024...16 * 1024 * 1024).contains(key.chunkSizeBytes),
              base64(key.key)?.count == 32, base64(key.noncePrefix)?.count == 8 else { return nil }
        return Photo(path: path, key: key, size: size)
    }

    private static func openDirect(_ wire: Wire, conversationId: String, senderId: String,
                                   nonce: Data, sealed: Data,
                                   snapshot: NotificationSnapshotStore.Snapshot) -> Data? {
        guard let identity = json(snapshot.secrets["crypto:e2ee_identity"]),
              let myPublic = identity["publicKey"] as? String,
              let myPrivate = identity["privateKey"] as? String,
              let myKeyId = identity["keyId"] as? String,
              fingerprint(myPublic) == myKeyId,
              let myKey = base64(myPrivate), myKey.count == 32 else { return nil }
        var cursor = 0
        guard let ephemeral = takePrefixed(sealed, at: &cursor), ephemeral.count == 65,
              let sender = takePrefixed(sealed, at: &cursor), sender.count == 65,
              let selfCopy = takePrefixed(sealed, at: &cursor), selfCopy.count >= 16,
              sealed.count - cursor >= 16,
              fingerprint(sender) == wire.sender_key_id else { return nil }
        let header = frame16([ephemeral, sender])
        let isSelf = senderId == snapshot.userId
        if isSelf {
            guard let own = base64(myPublic), sender == own else { return nil }
        } else {
            guard let pin = snapshot.secrets["e2ee_peer_key:\(conversationId)"],
                  let pinned = base64(pin), let own = base64(myPublic),
                  snapshot.secrets["e2ee_peer_account:\(conversationId)"] == senderId,
                  sender == pinned,
                  !isRejected(senderId: senderId, peer: sender, mine: own, snapshot: snapshot)
            else { return nil }
        }
        do {
            let privateKey = try P256.KeyAgreement.PrivateKey(rawRepresentation: myKey)
            let peer = try P256.KeyAgreement.PublicKey(x963Representation: sender)
            if isSelf {
                let shared = try privateKey.sharedSecretFromKeyAgreement(with: peer)
                let material = hkdf(shared.withUnsafeBytes { Data($0) }, salt: nonce,
                                    info: "MetoChat E2EE v1 self copy", length: 44)
                return try openAES(selfCopy, nonce: Data(material.suffix(12)),
                                   key: SymmetricKey(data: material.prefix(32)), aad: header)
            }
            let ephemeralKey = try P256.KeyAgreement.PublicKey(x963Representation: ephemeral)
            let one = try privateKey.sharedSecretFromKeyAgreement(with: peer).withUnsafeBytes { Data($0) }
            let two = try privateKey.sharedSecretFromKeyAgreement(with: ephemeralKey).withUnsafeBytes { Data($0) }
            let key = hkdf(one + two, salt: nonce, info: "MetoChat E2EE v1 message", length: 32)
            return try openAES(Data(sealed[cursor...]), nonce: nonce,
                               key: SymmetricKey(data: key), aad: header)
        } catch { return nil }
    }

    private static func openGroup(_ wire: Wire, groupId: String, senderId: String, epoch: Int,
                                  nonce: Data, sealed: Data,
                                  snapshot: NotificationSnapshotStore.Snapshot) -> Data? {
        guard let signature = wire.signature, !signature.isEmpty,
              let identity = json(snapshot.secrets["crypto:e2ee_identity"]),
              let myKeyId = identity["keyId"] as? String,
              let myPublic = identity["publicKey"] as? String,
              fingerprint(myPublic) == myKeyId else { return nil }
        let isSelf = senderId == snapshot.userId
        let senderPublic: String
        if isSelf {
            senderPublic = myPublic
        } else {
            guard let pin = snapshot.secrets["crypto:group-member-key:\(groupId):\(senderId)"],
                  !isRejected(senderId: senderId, peer: base64(pin),
                              mine: base64(myPublic), snapshot: snapshot) else { return nil }
            senderPublic = pin
        }
        guard fingerprint(senderPublic) == wire.sender_key_id else { return nil }
        let scope = isSelf ? myKeyId : "\(myKeyId)_\(wire.sender_key_id)"
        guard let raw = snapshot.secrets["crypto:group-sender-key:v1:\(groupId):\(senderId):\(scope)"],
              let material = groupMaterial(raw, epoch: epoch),
              let senderKey = base64(material.key), senderKey.count == 32,
              let signing = base64(material.signing), let sig = base64(signature) else { return nil }
        let signed = frame16([
            Data("MetoChat group message signature v1".utf8), Data(groupId.utf8),
            Data(String(epoch).utf8), Data(senderId.utf8), Data(wire.client_id.utf8),
            Data(wire.ciphertext.utf8), Data(wire.nonce.utf8),
        ])
        do {
            let signingKey = try P256.Signing.PublicKey(derRepresentation: signing)
            let signature = try P256.Signing.ECDSASignature(derRepresentation: sig)
            guard signingKey.isValidSignature(signature, for: signed) else { return nil }
            let aad = frame16([
                Data("MetoChat E2EE group message v1 context".utf8), Data(groupId.utf8),
                Data(String(epoch).utf8), Data(senderId.utf8), Data(wire.client_id.utf8),
            ])
            let key = hkdf(senderKey, salt: nonce, info: "MetoChat E2EE group message v1 key", length: 32)
            return try openAES(sealed, nonce: nonce, key: SymmetricKey(data: key), aad: aad)
        } catch { return nil }
    }

    private static func groupMaterial(_ raw: String, epoch: Int) -> (key: String, signing: String)? {
        let fields = raw.split(separator: "|", omittingEmptySubsequences: false)
        guard fields.first == "v1", fields.count > 1, (fields.count - 1) % 4 == 0 else { return nil }
        for i in stride(from: 1, to: fields.count, by: 4) {
            if fields[i] == String(epoch), fields[i + 3].isEmpty {
                return (String(fields[i + 1]), String(fields[i + 2]))
            }
        }
        return nil
    }

    private static func isRejected(senderId: String, peer: Data?, mine: Data?,
                                   snapshot: NotificationSnapshotStore.Snapshot) -> Bool {
        guard let peer, let mine else { return true }
        guard let raw = snapshot.secrets["crypto:e2ee_trusted_devices"] else { return false }
        // A malformed trust record must never silently become a new first-contact approval.
        guard let bytes = raw.data(using: .utf8),
              let entries = try? JSONSerialization.jsonObject(with: bytes) as? [String] else { return true }
        let first = mine.lexicographicallyPrecedes(peer) ? mine : peer
        let last = first == mine ? peer : mine
        let number = SHA256.hash(data: frame16([first, last])).prefix(16)
            .map { String(format: "%02X", $0) }.joined()
        return entries.contains("rejected:v2:\(senderId.utf16.count):\(senderId):\(number)")
    }

    private static func takePrefixed(_ data: Data, at offset: inout Int) -> Data? {
        guard data.count - offset >= 2 else { return nil }
        let size = (Int(data[offset]) << 8) | Int(data[offset + 1])
        offset += 2
        guard data.count - offset >= size else { return nil }
        defer { offset += size }
        return data.subdata(in: offset..<(offset + size))
    }

    private static func openAES(_ sealed: Data, nonce: Data, key: SymmetricKey, aad: Data) throws -> Data {
        let box = try AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: nonce),
                                        ciphertext: Data(sealed.dropLast(16)), tag: Data(sealed.suffix(16)))
        return try AES.GCM.open(box, using: key, authenticating: aad)
    }

    private static func hkdf(_ data: Data, salt: Data, info: String, length: Int) -> Data {
        let key = HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: data),
                                         salt: salt, info: Data(info.utf8), outputByteCount: length)
        return key.withUnsafeBytes { Data($0) }
    }

    private static func frame16(_ parts: [Data]) -> Data {
        var result = Data()
        for bytes in parts {
            withUnsafeBytes(of: UInt16(bytes.count).bigEndian) { result.append(contentsOf: $0) }
            result.append(bytes)
        }
        return result
    }

    private static func fingerprint(_ bytes: Data) -> String {
        SHA256.hash(data: bytes).prefix(16).map { String(format: "%02X", $0) }.joined()
    }

    private static func fingerprint(_ encoded: String) -> String? {
        base64(encoded).map { fingerprint($0) }
    }

    static func base64(_ value: String) -> Data? {
        guard value.count <= 32_768 else { return nil }
        let standard = value.replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        return Data(base64Encoded: standard + String(repeating: "=", count: (4 - standard.count % 4) % 4))
    }

    private static func json(_ raw: String?) -> [String: Any]? {
        guard let raw, let bytes = raw.data(using: .utf8), bytes.count <= 128 * 1024 else { return nil }
        return (try? JSONSerialization.jsonObject(with: bytes)) as? [String: Any]
    }

    private static func cleaned(_ raw: String) -> String? {
        let text = raw.replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty ? nil : String(text.prefix(240))
    }
}
