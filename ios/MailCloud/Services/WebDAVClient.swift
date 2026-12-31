import Foundation
import CryptoKit
import AVFoundation

actor WebDAVClient {
    static let rootURL = URL(string: "https://webdav.cloud.mail.ru/")!

    private let session: URLSession
    private let authorization: String
    let catalogAccountScope: String

    init(email: String, password: String) {
        let normalizedEmail = email.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        catalogAccountScope = SHA256.hash(data: Data(normalizedEmail.utf8))
            .map { String(format: "%02x", $0) }
            .joined()
        authorization = "Basic " + Data("\(email):\(password)".utf8).base64EncodedString()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 30
        configuration.timeoutIntervalForResource = 60 * 30
        configuration.httpShouldSetCookies = false
        session = URLSession(configuration: configuration)
    }

    func authorizationHeader() -> String { authorization }

    func testConnection() async throws {
        _ = try await propfind(Self.rootURL, depth: "0")
    }

    func listFolder(_ folderURL: URL) async throws -> [CloudItem] {
        let target = try normalizedFolderURL(folderURL)
        let rawItems = try await propfind(target, depth: "1")
        let currentPath = canonicalPath(target)
        var result: [CloudItem] = []

        for raw in rawItems {
            guard let itemURL = URL(string: raw.href, relativeTo: Self.rootURL)?.absoluteURL,
                  isInsideRoot(itemURL),
                  canonicalPath(itemURL) != currentPath else { continue }

            let decodedName = itemURL.lastPathComponent.removingPercentEncoding ?? itemURL.lastPathComponent
            let name = raw.displayName.isEmpty ? decodedName : raw.displayName
            if raw.isDirectory {
                if name.caseInsensitiveCompare(".mailcloud-catalog") == .orderedSame { continue }
                result.append(CloudItem(
                    url: itemURL, name: name, isDirectory: true, isVideo: false,
                    size: 0, modifiedAt: parseHTTPDate(raw.lastModified),
                    createdAt: parseISODate(raw.creationDate), etag: raw.etag.isEmpty ? nil : raw.etag
                ))
            } else if Self.isSupportedMediaFile(name) {
                result.append(CloudItem(
                    url: itemURL, name: name, isDirectory: false,
                    isVideo: Self.isVideoFile(name), size: max(0, raw.contentLength),
                    modifiedAt: parseHTTPDate(raw.lastModified),
                    createdAt: parseISODate(raw.creationDate), etag: raw.etag.isEmpty ? nil : raw.etag
                ))
            }
        }

        return result.sorted {
            if $0.isDirectory != $1.isDirectory { return $0.isDirectory }
            if $0.isDirectory { return $0.name.localizedStandardCompare($1.name) == .orderedAscending }
            if $0.mediaDate != $1.mediaDate { return $0.mediaDate > $1.mediaDate }
            return $0.name.localizedStandardCompare($1.name) == .orderedAscending
        }
    }

    func createFolder(parent: URL, name: String) async throws {
        let destination = try childResourceURL(parent: parent, name: name, directory: true)
        var request = makeRequest(destination)
        request.httpMethod = "MKCOL"
        let (_, response) = try await send(request)
        if [200, 201, 202, 204].contains(response.statusCode) { return }
        if [405, 409, 412].contains(response.statusCode), try await collectionExists(destination) { return }
        throw httpError(response.statusCode)
    }

    func uploadFile(from source: URL, fileName: String, mimeType: String, parent: URL) async throws -> (url: URL, metadata: RemoteMetadata) {
        guard FileManager.default.isReadableFile(atPath: source.path) else {
            throw messageError("Выбранный файл недоступен для чтения.")
        }
        guard Self.isSupportedMediaFile(fileName) else {
            throw messageError("Поддерживаются только фотографии и видео.")
        }

        let destination = try childResourceURL(parent: parent, name: fileName, directory: false)
        var request = makeRequest(destination)
        request.httpMethod = "PUT"
        request.setValue(mimeType.isEmpty ? "application/octet-stream" : mimeType, forHTTPHeaderField: "Content-Type")
        request.setValue("*", forHTTPHeaderField: "If-None-Match")

        let (_, response) = try await session.upload(for: request, fromFile: source)
        guard let http = response as? HTTPURLResponse else { throw messageError("Сервер не вернул HTTP-ответ.") }
        guard [200, 201, 202, 204].contains(http.statusCode) else {
            if http.statusCode == 409 || http.statusCode == 412 {
                throw messageError("Файл «\(fileName)» уже существует. Перезапись запрещена.")
            }
            throw httpError(http.statusCode)
        }
        let metadata = try await remoteMetadata(destination)
        return (destination, metadata)
    }

    func delete(_ item: CloudItem) async throws {
        guard isInsideRoot(item.url), !item.isDirectory else {
            throw messageError("Удалять можно только файл внутри облака.")
        }
        guard (item.etag?.isEmpty == false) || item.modifiedAt != nil else {
            throw messageError("Нельзя безопасно удалить файл без ETag или даты изменения.")
        }

        var request = makeRequest(item.url)
        request.httpMethod = "DELETE"
        if let etag = item.etag, !etag.isEmpty, !etag.hasPrefix("W/") {
            request.setValue(etag, forHTTPHeaderField: "If-Match")
        } else if let modifiedAt = item.modifiedAt {
            request.setValue(httpDate(modifiedAt), forHTTPHeaderField: "If-Unmodified-Since")
        }

        let (_, response) = try await send(request)
        if response.statusCode == 412 {
            throw messageError("Файл изменился в облаке. Удаление отменено для защиты новой версии.")
        }
        guard [200, 202, 204, 404].contains(response.statusCode) else { throw httpError(response.statusCode) }

        var gone = false
        for attempt in 0..<12 {
            if try await !resourceExists(item.url) { gone = true; break }
            if attempt < 11 { try await Task.sleep(nanoseconds: 450_000_000) }
        }
        guard gone else {
            throw messageError("Mail.ru принял DELETE, но файл всё ещё виден в облаке.")
        }
    }

    func downloadToTemporaryFile(_ url: URL) async throws -> URL {
        guard isInsideRoot(url) else {
            throw messageError("Отклонён адрес файла вне Mail.ru WebDAV.")
        }
        let (temporaryURL, response) = try await session.download(for: makeRequest(url))
        guard let http = response as? HTTPURLResponse,
              [200, 206].contains(http.statusCode) else {
            try? FileManager.default.removeItem(at: temporaryURL)
            throw httpError((response as? HTTPURLResponse)?.statusCode ?? -1)
        }
        let safeExtension = url.pathExtension.isEmpty ? "bin" : url.pathExtension
        let destination = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathExtension(safeExtension)
        try FileManager.default.moveItem(at: temporaryURL, to: destination)
        return destination
    }

    func downloadData(_ url: URL, limit: Int = 80 * 1024 * 1024) async throws -> Data {
        guard isInsideRoot(url) else { throw messageError("Отклонён адрес файла вне Mail.ru WebDAV.") }
        let (data, response) = try await send(makeRequest(url))
        guard [200, 206].contains(response.statusCode) else { throw httpError(response.statusCode) }
        guard data.count <= limit else { throw messageError("Файл слишком большой для предпросмотра.") }
        return data
    }

    func sha256(_ item: CloudItem) async throws -> String {
        guard isInsideRoot(item.url) else { throw messageError("Отклонён адрес файла вне Mail.ru WebDAV.") }
        let (temporaryURL, response) = try await session.download(for: makeRequest(item.url))
        guard let http = response as? HTTPURLResponse, [200, 206].contains(http.statusCode) else {
            throw httpError((response as? HTTPURLResponse)?.statusCode ?? -1)
        }

        var hasher = SHA256()
        let handle = try FileHandle(forReadingFrom: temporaryURL)
        defer { try? handle.close(); try? FileManager.default.removeItem(at: temporaryURL) }
        while let chunk = try handle.read(upToCount: 64 * 1024), !chunk.isEmpty {
            try Task.checkCancellation()
            hasher.update(data: chunk)
        }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    func remoteMetadata(_ url: URL) async throws -> RemoteMetadata {
        let entries = try await propfind(url, depth: "0")
        guard let raw = entries.first else { throw messageError("Не удалось получить свойства файла Mail.ru.") }
        return RemoteMetadata(
            size: max(0, raw.contentLength),
            modifiedAt: parseHTTPDate(raw.lastModified),
            createdAt: parseISODate(raw.creationDate),
            etag: raw.etag.isEmpty ? nil : raw.etag
        )
    }

    // Shared-catalog methods are used by the iOS journal publisher.
    func uploadText(_ url: URL, text: String, createOnly: Bool) async throws {
        guard isInsideRoot(url) else { throw messageError("Отклонён адрес файла общего каталога.") }
        var request = makeRequest(url)
        request.httpMethod = "PUT"
        request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        if createOnly { request.setValue("*", forHTTPHeaderField: "If-None-Match") }
        let (_, response) = try await session.upload(for: request, from: Data(text.utf8))
        guard let http = response as? HTTPURLResponse else {
            throw messageError("Сервер не вернул HTTP-ответ.")
        }
        if [200, 201, 202, 204].contains(http.statusCode) { return }
        if createOnly && http.statusCode == 412 {
            let (existing, readResponse) = try await send(makeRequest(url))
            if readResponse.statusCode == 200, String(data: existing, encoding: .utf8) == text { return }
            throw messageError("Конфликт неизменяемого события общего каталога.")
        }
        throw httpError(http.statusCode)
    }

    func readText(_ url: URL, limit: Int = 256 * 1024) async throws -> String {
        let data = try await downloadData(url, limit: limit)
        guard let text = String(data: data, encoding: .utf8) else { throw messageError("Файл общего каталога не является UTF-8.") }
        return text
    }

    func collectionExistsPublic(_ url: URL) async throws -> Bool {
        do {
            return try await collectionExists(url)
        } catch let error as NSError where error.code == 404 {
            return false
        }
    }

    private func resourceExists(_ url: URL) async throws -> Bool {
        guard isInsideRoot(url) else { return false }
        var request = makeRequest(url)
        request.httpMethod = "HEAD"
        let (_, response) = try await send(request)
        if response.statusCode == 404 { return false }
        if [200, 204].contains(response.statusCode) { return true }
        if [405, 501].contains(response.statusCode) { return !(try await propfind(url, depth: "0")).isEmpty }
        throw httpError(response.statusCode)
    }

    private func collectionExists(_ url: URL) async throws -> Bool {
        let entries = try await propfind(url, depth: "0")
        return entries.contains(where: { $0.isDirectory })
    }

    private func propfind(_ url: URL, depth: String) async throws -> [DAVRawItem] {
        guard isInsideRoot(url) else { throw messageError("Отклонён адрес за пределами Mail.ru WebDAV.") }
        let body = """
        <?xml version="1.0" encoding="utf-8"?>
        <d:propfind xmlns:d="DAV:"><d:prop>
        <d:displayname/><d:getcontentlength/><d:getlastmodified/>
        <d:creationdate/><d:getetag/><d:getcontenttype/><d:resourcetype/>
        </d:prop></d:propfind>
        """
        var request = makeRequest(url)
        request.httpMethod = "PROPFIND"
        request.setValue(depth, forHTTPHeaderField: "Depth")
        request.setValue("application/xml; charset=utf-8", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data(body.utf8)
        let (data, response) = try await send(request)
        guard [200, 207].contains(response.statusCode) else { throw httpError(response.statusCode) }
        return try DAVMultiStatusParser().parse(data)
    }

    private func send(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw messageError("Сервер не вернул HTTP-ответ.") }
        return (data, http)
    }

    private func makeRequest(_ url: URL) -> URLRequest {
        var request = URLRequest(url: url)
        request.setValue(authorization, forHTTPHeaderField: "Authorization")
        request.setValue("MailCloud-iOS/1.0", forHTTPHeaderField: "User-Agent")
        request.cachePolicy = .reloadIgnoringLocalCacheData
        return request
    }

    private func normalizedFolderURL(_ url: URL) throws -> URL {
        guard isInsideRoot(url) else { throw messageError("Отклонён адрес папки вне облака.") }
        guard !url.path.hasSuffix("/") else { return url }
        var components = URLComponents(url: url, resolvingAgainstBaseURL: false)!
        components.percentEncodedPath += "/"
        return components.url!
    }

    private func childResourceURL(parent: URL, name: String, directory: Bool) throws -> URL {
        guard isInsideRoot(parent) else { throw messageError("Отклонён адрес родительской папки вне облака.") }
        let value = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty, value != ".", value != "..", !value.contains("/"), !value.contains("\\"),
              !value.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else {
            throw messageError("Недопустимое имя файла или папки.")
        }
        return parent.appendingPathComponent(value, isDirectory: directory)
    }

    private func isInsideRoot(_ url: URL) -> Bool {
        guard let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
              components.scheme?.lowercased() == "https",
              components.host?.lowercased() == "webdav.cloud.mail.ru",
              components.user == nil, components.password == nil,
              components.port == nil || components.port == 443 else { return false }
        return components.path.hasPrefix("/")
    }

    private func canonicalPath(_ url: URL) -> String {
        var path = url.standardizedFileURL.path
        while path.count > 1 && path.hasSuffix("/") { path.removeLast() }
        return path
    }

    private func parseHTTPDate(_ value: String) -> Date? {
        guard !value.isEmpty else { return nil }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        formatter.dateFormat = "EEE, dd MMM yyyy HH:mm:ss zzz"
        return formatter.date(from: value)
    }

    private func parseISODate(_ value: String) -> Date? {
        guard !value.isEmpty else { return nil }
        let formatter = ISO8601DateFormatter()
        return formatter.date(from: value)
    }

    private func httpDate(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        formatter.dateFormat = "EEE, dd MMM yyyy HH:mm:ss 'GMT'"
        return formatter.string(from: date)
    }

    private func httpError(_ code: Int) -> NSError {
        let message: String
        switch code {
        case 401, 403: message = "Mail.ru отклонил авторизацию. Проверь почту и пароль внешнего приложения."
        case 404: message = "Файл или папка больше не существует."
        case 409: message = "Конфликт пути WebDAV."
        case 412: message = "Файл изменился или уже существует."
        case 423: message = "Файл временно заблокирован сервером."
        case 429: message = "Mail.ru временно ограничил частоту запросов. Повтори позже."
        case 500...599: message = "Ошибка сервера Mail.ru (HTTP \(code))."
        default: message = "Ошибка WebDAV (HTTP \(code))."
        }
        return messageError(message, code: code)
    }

    private func messageError(_ message: String, code: Int = 1) -> NSError {
        NSError(domain: "MailCloud.WebDAV", code: code,
                userInfo: [NSLocalizedDescriptionKey: message])
    }

    static func isVideoFile(_ name: String) -> Bool {
        let ext = URL(fileURLWithPath: name).pathExtension.lowercased()
        return ["mp4", "mov", "m4v", "avi", "mkv", "3gp", "mpg", "mpeg", "webm", "mts", "m2ts", "ts"].contains(ext)
    }

    static func isSupportedMediaFile(_ name: String) -> Bool {
        let ext = URL(fileURLWithPath: name).pathExtension.lowercased()
        let images = ["jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp",
                      "tif", "tiff", "dng", "cr2", "cr3", "nef", "arw", "avif", "orf", "rw2"]
        let videos = ["mp4", "mov", "m4v", "avi", "mkv", "3gp", "mpg", "mpeg",
                      "webm", "mts", "m2ts", "ts"]
        return images.contains(ext) || videos.contains(ext)
    }
}
