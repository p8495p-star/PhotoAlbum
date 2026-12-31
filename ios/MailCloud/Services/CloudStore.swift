import Foundation
import Photos
import SwiftUI
import AVFoundation

@MainActor
final class CloudStore: ObservableObject {
    @Published private(set) var isConnected = false
    @Published private(set) var email = ""
    @Published private(set) var items: [CloudItem] = []
    @Published private(set) var isLoading = false
    @Published private(set) var uploadStatus = ""
    @Published private(set) var isSearchingDuplicates = false
    @Published private(set) var duplicateStatus = ""
    @Published private(set) var duplicateGroups: [DuplicateGroup] = []
    @Published var currentFolderURL = WebDAVClient.rootURL
    @Published var currentFolderName = "Все файлы"
    @Published var errorMessage: String?

    private var client: WebDAVClient?
    private var folderStack: [FolderLocation] = []

    var canGoUp: Bool { !folderStack.isEmpty }

    func restoreCredentials() async {
        do {
            guard let saved = try CredentialStore.load() else { return }
            try await connect(email: saved.email, password: saved.password, save: false)
        } catch {
            AppLog.record("RESTORE_CREDENTIALS", error: error)
            errorMessage = error.localizedDescription
        }
    }

    func connect(email enteredEmail: String, password: String, save: Bool = true) async throws {
        let cleanEmail = enteredEmail.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanEmail.isEmpty, !password.isEmpty else {
            throw NSError(domain: "MailCloud.Login", code: 1,
                          userInfo: [NSLocalizedDescriptionKey: "Введи адрес почты и пароль внешнего приложения."])
        }

        isLoading = true
        defer { isLoading = false }
        let newClient = WebDAVClient(email: cleanEmail, password: password)
        try await newClient.testConnection()
        if save { try CredentialStore.save(email: cleanEmail, password: password) }

        client = newClient
        email = cleanEmail
        isConnected = true
        currentFolderURL = WebDAVClient.rootURL
        currentFolderName = "Все файлы"
        folderStack.removeAll()
        errorMessage = nil

        do { try await newClient.publishPendingCatalogEvents() }
        catch { AppLog.record("PUBLISH_PENDING_CATALOG", error: error) }

        await refresh()
    }

    func disconnect() {
        CredentialStore.clear()
        client = nil
        email = ""
        isConnected = false
        items = []
        folderStack.removeAll()
        currentFolderURL = WebDAVClient.rootURL
        currentFolderName = "Все файлы"
        duplicateGroups = []
    }

    func refresh() async {
        guard let client else { return }
        isLoading = true
        defer { isLoading = false }
        do {
            items = try await client.listFolder(currentFolderURL)
            errorMessage = nil
        } catch {
            AppLog.record("WEBDAV_LIST_FOLDER", error: error)
            errorMessage = error.localizedDescription
        }
    }

    func openFolder(_ item: CloudItem) async {
        guard item.isDirectory else { return }
        folderStack.append(FolderLocation(url: currentFolderURL, name: currentFolderName))
        currentFolderURL = item.url
        currentFolderName = item.name
        await refresh()
    }

    func goBack() async {
        guard let previous = folderStack.popLast() else { return }
        currentFolderURL = previous.url
        currentFolderName = previous.name
        await refresh()
    }

    func goToRoot() async {
        folderStack.removeAll()
        currentFolderURL = WebDAVClient.rootURL
        currentFolderName = "Все файлы"
        await refresh()
    }

    func createFolder(_ name: String) async throws {
        guard let client else { throw notConnectedError() }
        try await client.createFolder(parent: currentFolderURL, name: name)
        await refresh()
    }

    func upload(_ selected: [PickedMedia]) async -> UploadOutcome {
        guard let client else {
            return UploadOutcome(uploaded: [], failures: ["Облако не подключено."], catalogWarnings: [])
        }
        guard !selected.isEmpty else {
            return UploadOutcome(uploaded: [], failures: ["Не выбраны фотографии или видео."], catalogWarnings: [])
        }

        var uploaded: [PickedMedia] = []
        var failures: [String] = []
        var catalogWarnings: [String] = []

        for (index, media) in selected.enumerated() {
            uploadStatus = "Загружаю \(index + 1) из \(selected.count): \(media.fileName)"
            do {
                let result = try await client.uploadFile(
                    from: media.fileURL,
                    fileName: media.fileName,
                    mimeType: media.mimeType,
                    parent: currentFolderURL
                )
                let cloudItem = CloudItem(
                    url: result.url,
                    name: media.fileName,
                    isDirectory: false,
                    isVideo: WebDAVClient.isVideoFile(media.fileName),
                    size: result.metadata.size,
                    modifiedAt: result.metadata.modifiedAt,
                    createdAt: result.metadata.createdAt,
                    etag: result.metadata.etag
                )
                do {
                    try await client.publishUpsert(cloudItem)
                } catch {
                    catalogWarnings.append("\(media.fileName): файл загружен, событие синхронизации будет повторено позже.")
                    AppLog.record("PUBLISH_UPLOAD_EVENT", error: error)
                }
                uploaded.append(media)
            } catch {
                failures.append("\(media.fileName): \(error.localizedDescription)")
                AppLog.record("UPLOAD_FILE", error: error)
            }
            try? FileManager.default.removeItem(at: media.fileURL)
        }

        uploadStatus = ""
        await refresh()
        return UploadOutcome(uploaded: uploaded, failures: failures, catalogWarnings: catalogWarnings)
    }

    func deleteCloudItem(_ item: CloudItem) async throws {
        guard let client else { throw notConnectedError() }
        try await client.delete(item)
        do { try await client.publishDelete(item) }
        catch { AppLog.record("PUBLISH_DELETE_EVENT", error: error) }
        items.removeAll { $0.id == item.id }
    }

    func deleteCloudItems(_ selected: [CloudItem]) async -> [String] {
        var errors: [String] = []
        for item in selected {
            do {
                try await deleteCloudItem(item)
            } catch {
                errors.append("\(item.name): \(error.localizedDescription)")
                AppLog.record("DELETE_CLOUD_FILE", error: error)
            }
        }
        await refresh()
        return errors
    }

    func downloadData(for item: CloudItem) async throws -> Data {
        guard let client else { throw notConnectedError() }
        return try await client.downloadData(item.url)
    }

    func makeVideoPlayer(for item: CloudItem) async throws -> AVPlayer {
        guard let client else { throw notConnectedError() }
        let authorization = await client.authorizationHeader()
        let asset = AVURLAsset(
            url: item.url,
            options: ["AVURLAssetHTTPHeaderFieldsKey": ["Authorization": authorization]]
        )
        return AVPlayer(playerItem: AVPlayerItem(asset: asset))
    }

    func saveToPhotos(_ item: CloudItem) async throws {
        guard let client else { throw notConnectedError() }
        let temporaryURL = try await client.downloadToTemporaryFile(item.url)
        defer { try? FileManager.default.removeItem(at: temporaryURL) }

        let authorization = await withCheckedContinuation {
            (continuation: CheckedContinuation<PHAuthorizationStatus, Never>) in
            PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
                continuation.resume(returning: status)
            }
        }
        guard authorization == .authorized else {
            throw NSError(domain: "MailCloud.Photos", code: 10,
                          userInfo: [NSLocalizedDescriptionKey:
                            "Нет разрешения сохранять файлы в Фото на iPhone."])
        }

        try await withCheckedThrowingContinuation {
            (continuation: CheckedContinuation<Void, Error>) in
            PHPhotoLibrary.shared().performChanges({
                if item.isVideo {
                    PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: temporaryURL)
                } else {
                    PHAssetChangeRequest.creationRequestForAssetFromImage(atFileURL: temporaryURL)
                }
            }, completionHandler: { success, error in
                if success {
                    continuation.resume(returning: ())
                } else {
                    continuation.resume(throwing: error ?? NSError(
                        domain: "MailCloud.Photos", code: 11,
                        userInfo: [NSLocalizedDescriptionKey: "Не удалось сохранить файл в Фото."]
                    ))
                }
            })
        }
    }

    func findDuplicates() async throws {
        guard let client else { throw notConnectedError() }
        isSearchingDuplicates = true
        duplicateGroups = []
        duplicateStatus = "Сканирую папки облака…"
        defer {
            isSearchingDuplicates = false
            duplicateStatus = ""
        }

        var folders: [URL] = [WebDAVClient.rootURL]
        var visited = Set<String>()
        var files: [CloudItem] = []

        while let folder = folders.popLast() {
            try Task.checkCancellation()
            let key = folder.absoluteString
            guard visited.insert(key).inserted else { continue }
            let children = try await client.listFolder(folder)
            for child in children {
                if child.isDirectory {
                    folders.append(child.url)
                } else {
                    files.append(child)
                }
            }
            duplicateStatus = "Папок: \(visited.count) • файлов: \(files.count)"
            if files.count > 30_000 {
                throw NSError(domain: "MailCloud.Duplicates", code: 2,
                              userInfo: [NSLocalizedDescriptionKey:
                                "Найдено более 30 000 медиафайлов. Ограничил сканирование для защиты памяти."])
            }
        }

        // Hash at most 50 same-size candidates per manual run, matching the
        // Android review limit and protecting mobile data, battery and memory.
        let candidateFiles = Dictionary(grouping: files.filter { $0.size > 0 }, by: \.size)
            .values.filter { $0.count > 1 }
            .flatMap { $0 }
        let candidates = Array(candidateFiles.prefix(50))
        let totalCandidates = candidates.count
        var processed = 0
        var byHash: [String: [CloudItem]] = [:]

        for item in candidates {
                try Task.checkCancellation()
                processed += 1
                duplicateStatus = "Проверяю SHA-256: \(processed) из \(totalCandidates)"
                do {
                    let hash = try await client.sha256(item)
                    byHash["\(item.size):\(hash)", default: []].append(item)
                } catch {
                    AppLog.record("DUPLICATE_HASH", error: error)
                }
            }
        }

        duplicateGroups = byHash.compactMap { key, values in
            guard values.count > 1 else { return nil }
            return DuplicateGroup(
                id: key,
                files: values.sorted { $0.mediaDate < $1.mediaDate }
            )
        }.sorted { $0.files.count > $1.files.count }
    }

    private func notConnectedError() -> NSError {
        NSError(domain: "MailCloud.Connection", code: 1,
                userInfo: [NSLocalizedDescriptionKey: "Сначала подключись к облаку Mail.ru."])
    }
}
