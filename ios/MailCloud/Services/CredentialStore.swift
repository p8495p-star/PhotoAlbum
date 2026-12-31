import Foundation
import Security

enum CredentialStore {
    private static let service = "ru.mailcloud.ios.credentials"
    private static let accountKey = "mailcloud.ios.email"

    static func save(email: String, password: String) throws {
        let data = Data(password.utf8)
        let baseQuery: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: email,
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        ]

        let status = SecItemAdd(baseQuery as CFDictionary, nil)
        if status == errSecDuplicateItem {
            let query: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: service,
                kSecAttrAccount as String: email
            ]
            let update: [String: Any] = [
                kSecValueData as String: data,
                kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            ]
            let updateStatus = SecItemUpdate(query as CFDictionary, update as CFDictionary)
            guard updateStatus == errSecSuccess else {
                throw keychainError(updateStatus)
            }
        } else if status != errSecSuccess {
            throw keychainError(status)
        }

        UserDefaults.standard.set(email, forKey: accountKey)
    }

    static func load() throws -> (email: String, password: String)? {
        guard let email = UserDefaults.standard.string(forKey: accountKey), !email.isEmpty else {
            return nil
        }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: email,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]

        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = result as? Data,
              let password = String(data: data, encoding: .utf8) else {
            throw keychainError(status)
        }
        return (email, password)
    }

    static func clear() {
        if let email = UserDefaults.standard.string(forKey: accountKey) {
            let query: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: service,
                kSecAttrAccount as String: email
            ]
            SecItemDelete(query as CFDictionary)
        }
        UserDefaults.standard.removeObject(forKey: accountKey)
    }

    private static func keychainError(_ status: OSStatus) -> NSError {
        NSError(
            domain: "MailCloud.Keychain",
            code: Int(status),
            userInfo: [NSLocalizedDescriptionKey:
                "Не удалось безопасно сохранить данные входа (Keychain: \(status))."]
        )
    }
}
