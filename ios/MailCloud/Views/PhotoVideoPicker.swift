import Foundation
import Photos
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

struct PhotoVideoPicker: UIViewControllerRepresentable {
    let onFinish: ([PickedMedia], [String]) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onFinish: onFinish)
    }

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var configuration = PHPickerConfiguration(photoLibrary: .shared())
        configuration.selectionLimit = 0
        configuration.filter = .any(of: [.images, .videos])
        configuration.preferredAssetRepresentationMode = .current

        let picker = PHPickerViewController(configuration: configuration)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: PHPickerViewController, context: Context) {}

    final class Coordinator: NSObject, PHPickerViewControllerDelegate {
        private let onFinish: ([PickedMedia], [String]) -> Void

        init(onFinish: @escaping ([PickedMedia], [String]) -> Void) {
            self.onFinish = onFinish
        }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            picker.dismiss(animated: true)
            guard !results.isEmpty else {
                onFinish([], [])
                return
            }

            let group = DispatchGroup()
            let lock = NSLock()
            var loaded: [PickedMedia] = []
            var errors: [String] = []

            for result in results {
                let provider = result.itemProvider
                let identifiers = provider.registeredTypeIdentifiers
                guard let typeIdentifier = identifiers.first(where: { identifier in
                    guard let type = UTType(identifier) else { return false }
                    return type.conforms(to: .image) || type.conforms(to: .movie) || type.conforms(to: .video)
                }) else {
                    lock.lock()
                    errors.append(provider.suggestedName ?? "Неизвестный файл")
                    lock.unlock()
                    continue
                }

                group.enter()
                provider.loadFileRepresentation(forTypeIdentifier: typeIdentifier) { sourceURL, error in
                    defer { group.leave() }
                    guard let sourceURL else {
                        lock.lock()
                        errors.append("\(provider.suggestedName ?? "Медиафайл"): \(error?.localizedDescription ?? "не удалось прочитать файл")")
                        lock.unlock()
                        return
                    }

                    let type = UTType(typeIdentifier)
                    let ext = sourceURL.pathExtension.isEmpty
                        ? (type?.preferredFilenameExtension ?? "bin")
                        : sourceURL.pathExtension
                    let suggested = provider.suggestedName ?? sourceURL.deletingPathExtension().lastPathComponent
                    let base = (suggested as NSString).deletingPathExtension
                    let safeBase = base
                        .replacingOccurrences(of: "/", with: "_")
                        .replacingOccurrences(of: "\\", with: "_")
                    let fileName = "\(safeBase.isEmpty ? "MailCloud-media" : safeBase).\(ext)"
                    let destination = FileManager.default.temporaryDirectory
                        .appendingPathComponent(UUID().uuidString)
                        .appendingPathExtension(ext)

                    do {
                        try FileManager.default.copyItem(at: sourceURL, to: destination)
                        let picked = PickedMedia(
                            fileURL: destination,
                            fileName: fileName,
                            mimeType: type?.preferredMIMEType ?? "application/octet-stream",
                            assetIdentifier: result.assetIdentifier
                        )
                        lock.lock()
                        loaded.append(picked)
                        lock.unlock()
                    } catch {
                        lock.lock()
                        errors.append("\(fileName): \(error.localizedDescription)")
                        lock.unlock()
                    }
                }
            }

            group.notify(queue: .main) {
                self.onFinish(loaded, errors)
            }
        }
    }
}

enum PhotoLibraryDeletion {
    static func deleteUploadedOriginals(_ media: [PickedMedia]) async throws -> Int {
        let identifiers = Array(Set(media.compactMap(\.assetIdentifier)))
        guard !identifiers.isEmpty else {
            throw NSError(domain: "MailCloud.Photos", code: 1,
                          userInfo: [NSLocalizedDescriptionKey:
                            "iOS не передал идентификаторы выбранных оригиналов. Удаление недоступно для этого выбора."])
        }

        let status = await withCheckedContinuation { continuation in
            PHPhotoLibrary.requestAuthorization(for: .readWrite) { status in
                continuation.resume(returning: status)
            }
        }
        guard status == .authorized || status == .limited else {
            throw NSError(domain: "MailCloud.Photos", code: 2,
                          userInfo: [NSLocalizedDescriptionKey:
                            "Нет разрешения на изменение фотобиблиотеки. Файлы в облаке уже загружены и не затронуты."])
        }

        let fetched = PHAsset.fetchAssets(withLocalIdentifiers: identifiers, options: nil)
        guard fetched.count > 0 else {
            throw NSError(domain: "MailCloud.Photos", code: 3,
                          userInfo: [NSLocalizedDescriptionKey:
                            "Выбранные оригиналы не найдены в фотобиблиотеке или больше недоступны."])
        }

        let assets = fetched.objects(at: IndexSet(integersIn: 0..<fetched.count)) as NSArray
        return try await withCheckedThrowingContinuation { continuation in
            PHPhotoLibrary.shared().performChanges({
                PHAssetChangeRequest.deleteAssets(assets)
            }, completionHandler: { success, error in
                if success {
                    continuation.resume(returning: fetched.count)
                } else {
                    continuation.resume(throwing: error ?? NSError(
                        domain: "MailCloud.Photos", code: 4,
                        userInfo: [NSLocalizedDescriptionKey: "iOS не завершил удаление выбранных оригиналов."]
                    ))
                }
            })
        }
    }
}
