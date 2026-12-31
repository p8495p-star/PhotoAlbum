import Foundation

enum AppLog {
    private static let lock = NSLock()

    static var fileURL: URL {
        let directory = FileManager.default.urls(
            for: .applicationSupportDirectory,
            in: .userDomainMask
        )[0].appendingPathComponent("MailCloud", isDirectory: true)
        try? FileManager.default.createDirectory(
            at: directory,
            withIntermediateDirectories: true
        )
        return directory.appendingPathComponent("mailcloud-ios.log")
    }

    static func record(_ event: String, error: Error) {
        let timestamp = ISO8601DateFormatter().string(from: Date())
        let message = error.localizedDescription
            .replacingOccurrences(of: "\n", with: " ")
            .replacingOccurrences(of: "\r", with: " ")
        let line = "[\(timestamp)] \(event): \(message)\n"
        lock.lock()
        defer { lock.unlock() }

        let url = fileURL
        if !FileManager.default.fileExists(atPath: url.path) {
            FileManager.default.createFile(atPath: url.path, contents: nil)
        }
        guard let handle = try? FileHandle(forWritingTo: url) else { return }
        defer { try? handle.close() }
        do {
            try handle.seekToEnd()
            try handle.write(contentsOf: Data(line.utf8))
        } catch {
            // Diagnostics must never interrupt the main application flow.
        }
    }

    static func clear() {
        lock.lock()
        defer { lock.unlock() }
        try? Data().write(to: fileURL, options: .atomic)
    }
}
