import AVKit
import Photos
import SwiftUI
import UIKit

@MainActor
struct ContentView: View {
    @StateObject private var store = CloudStore()
    @StateObject private var radio = RadioPlayer()

    var body: some View {
        Group {
            if store.isConnected {
                TabView {
                    CloudBrowserView(store: store)
                        .tabItem { Label("Облако", systemImage: "cloud") }
                    RadioView(radio: radio)
                        .tabItem { Label("Радио", systemImage: "radio") }
                    DuplicatesView(store: store)
                        .tabItem { Label("Дубли", systemImage: "square.on.square") }
                    SettingsView(store: store)
                        .tabItem { Label("Настройки", systemImage: "gearshape") }
                }
            } else {
                LoginView(store: store)
            }
        }
        .task {
            if !store.isConnected {
                await store.restoreCredentials()
            }
        }
    }
}

private struct LoginView: View {
    @ObservedObject var store: CloudStore
    @State private var email = ""
    @State private var password = ""
    @State private var didLoadStoredEmail = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 18) {
                Image(systemName: "cloud.fill")
                    .font(.system(size: 54))
                    .foregroundStyle(.blue)
                    .padding(.bottom, 4)
                Text("MailCloud")
                    .font(.largeTitle.bold())
                Text("Фото и видео • радио • синхронизация с Android и ТВ")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)

                VStack(spacing: 12) {
                    TextField("Почта Mail.ru", text: $email)
                        .textContentType(.username)
                        .keyboardType(.emailAddress)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .textFieldStyle(.roundedBorder)
                    SecureField("Пароль внешнего приложения", text: $password)
                        .textContentType(.password)
                        .textFieldStyle(.roundedBorder)
                    Button {
                        Task {
                            do {
                                try await store.connect(email: email, password: password)
                                password = ""
                            } catch {
                                store.errorMessage = error.localizedDescription
                                AppLog.record("LOGIN", error: error)
                            }
                        }
                    } label: {
                        HStack {
                            if store.isLoading { ProgressView().tint(.white) }
                            Text(store.isLoading ? "Подключаю…" : "Подключить облако")
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(store.isLoading || email.trimmingCharacters(in: .whitespaces).isEmpty || password.isEmpty)
                }

                Text("Используй пароль внешнего приложения Mail.ru. Данные входа хранятся в системном Keychain этого iPhone.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Spacer(minLength: 0)
            }
            .padding(24)
            .frame(maxWidth: 480)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color(uiColor: .systemGroupedBackground))
            .navigationTitle("Вход")
            .navigationBarTitleDisplayMode(.inline)
            .alert("Не удалось подключиться", isPresented: Binding(
                get: { store.errorMessage != nil },
                set: { if !$0 { store.errorMessage = nil } }
            )) {
                Button("OK", role: .cancel) { store.errorMessage = nil }
            } message: {
                Text(store.errorMessage ?? "")
            }
            .task {
                if !didLoadStoredEmail {
                    didLoadStoredEmail = true
                    email = (try? CredentialStore.load()?.email) ?? ""
                }
            }
        }
    }
}

private struct CloudBrowserView: View {
    @ObservedObject var store: CloudStore
    @State private var showingPicker = false
    @State private var showingCreateFolder = false
    @State private var folderName = ""
    @State private var previewItem: CloudItem?
    @State private var pendingCloudDelete: CloudItem?
    @State private var showingCloudDelete = false
    @State private var showingDeleteUploaded = false
    @State private var deleteCandidates: [PickedMedia] = []
    @State private var operationMessage: String?
    @State private var pendingUploadMessage: String?
    @State private var isDeletingLocal = false

    var body: some View {
        NavigationStack {
            Group {
                if store.isLoading && store.items.isEmpty {
                    ProgressView("Загружаю список файлов…")
                } else if store.items.isEmpty && store.errorMessage != nil {
                    ContentUnavailableView(
                        "Не удалось загрузить содержимое",
                        systemImage: "exclamationmark.triangle",
                        description: Text(store.errorMessage ?? "Ошибка подключения к облаку.")
                    )
                } else if store.items.isEmpty {
                    ContentUnavailableView(
                        "Папка пуста",
                        systemImage: "folder",
                        description: Text("Здесь пока нет фотографий, видео или папок.")
                    )
                } else {
                    List {
                        if !store.errorMessage.isNilOrEmpty {
                            Section {
                                Label(store.errorMessage ?? "", systemImage: "exclamationmark.triangle")
                                    .foregroundStyle(.red)
                            }
                        }
                        ForEach(store.items) { item in
                            CloudItemRow(item: item)
                                .contentShape(Rectangle())
                                .onTapGesture {
                                    if item.isDirectory {
                                        Task { await store.openFolder(item) }
                                    } else {
                                        previewItem = item
                                    }
                                }
                                .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                                    if !item.isDirectory {
                                        Button(role: .destructive) {
                                            pendingCloudDelete = item
                                            showingCloudDelete = true
                                        } label: {
                                            Label("Удалить", systemImage: "trash")
                                        }
                                    }
                                }
                        }
                    }
                    .listStyle(.insetGrouped)
                    .refreshable { await store.refresh() }
                }
            }
            .navigationTitle(store.currentFolderName)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItemGroup(placement: .topBarLeading) {
                    if store.canGoUp {
                        Button {
                            Task { await store.goBack() }
                        } label: {
                            Image(systemName: "chevron.left")
                        }
                        .accessibilityLabel("Назад")
                    }
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Menu {
                        Button {
                            showingPicker = true
                        } label: {
                            Label("Загрузить фото и видео", systemImage: "arrow.up.circle")
                        }
                        Button {
                            showingCreateFolder = true
                        } label: {
                            Label("Создать папку", systemImage: "folder.badge.plus")
                        }
                        Button {
                            Task { await store.goToRoot() }
                        } label: {
                            Label("Корень облака", systemImage: "house")
                        }
                        Button {
                            Task { await store.refresh() }
                        } label: {
                            Label("Обновить", systemImage: "arrow.clockwise")
                        }
                    } label: {
                        Image(systemName: "ellipsis.circle")
                    }
                }
            }
            .overlay(alignment: .bottom) {
                if !store.uploadStatus.isEmpty || isDeletingLocal {
                    HStack(spacing: 10) {
                        ProgressView()
                        Text(isDeletingLocal ? "Удаляю выбранные оригиналы из Фото…" : store.uploadStatus)
                            .font(.footnote).lineLimit(2)
                    }
                    .padding(12)
                    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14))
                    .padding()
                }
            }
            .sheet(isPresented: $showingPicker) {
                PhotoVideoPicker { loaded, pickerErrors in
                    Task { @MainActor in
                        guard !loaded.isEmpty else {
                            operationMessage = pickerErrors.isEmpty
                                ? "Файлы не выбраны."
                                : pickerErrors.joined(separator: "\n")
                            return
                        }
                        let outcome = await store.upload(loaded)
                        var messages: [String] = []
                        messages.append("Загружено: \(outcome.uploadedCount) из \(outcome.totalCount).")
                        if !outcome.failures.isEmpty {
                            messages.append("Ошибки:\n" + outcome.failures.joined(separator: "\n"))
                        }
                        if !pickerErrors.isEmpty {
                            messages.append("Не удалось прочитать:\n" + pickerErrors.joined(separator: "\n"))
                        }
                        if !outcome.catalogWarnings.isEmpty {
                            messages.append(outcome.catalogWarnings.joined(separator: "\n"))
                        }
                        let summary = messages.joined(separator: "\n\n")
                        deleteCandidates = outcome.uploaded.filter { $0.assetIdentifier != nil }
                        if !deleteCandidates.isEmpty {
                            pendingUploadMessage = summary
                            showingDeleteUploaded = true
                        } else {
                            operationMessage = summary
                        }
                    }
                }
            }
            .sheet(item: $previewItem) { item in
                CloudMediaPreview(item: item, store: store)
            }
            .alert("Создать папку", isPresented: $showingCreateFolder) {
                TextField("Название папки", text: $folderName)
                Button("Создать") {
                    let name = folderName.trimmingCharacters(in: .whitespacesAndNewlines)
                    folderName = ""
                    guard !name.isEmpty else { return }
                    Task {
                        do { try await store.createFolder(name) }
                        catch {
                            operationMessage = error.localizedDescription
                            AppLog.record("CREATE_CLOUD_FOLDER", error: error)
                        }
                    }
                }
                Button("Отмена", role: .cancel) { folderName = "" }
            }
            .alert("Удалить файл из облака?", isPresented: $showingCloudDelete) {
                Button("Удалить из облака", role: .destructive) {
                    guard let item = pendingCloudDelete else { return }
                    Task {
                        do { try await store.deleteCloudItem(item) }
                        catch {
                            operationMessage = error.localizedDescription
                            AppLog.record("DELETE_CLOUD_FILE", error: error)
                        }
                        pendingCloudDelete = nil
                    }
                }
                Button("Отмена", role: .cancel) { pendingCloudDelete = nil }
            } message: {
                Text("Файл «\(pendingCloudDelete?.name ?? "")» будет удалён из Mail.ru. Оригинал в Фото на iPhone не изменится.")
            }
            .confirmationDialog(
                "Файлы загружены в облако",
                isPresented: $showingDeleteUploaded,
                titleVisibility: .visible
            ) {
                Button("Удалить загруженные оригиналы с iPhone", role: .destructive) {
                    let candidates = deleteCandidates
                    isDeletingLocal = true
                    Task {
                        do {
                            let deleted = try await PhotoLibraryDeletion.deleteUploadedOriginals(candidates)
                            operationMessage = "Удалено из Фото на iPhone: \(deleted). Загруженные копии остались в облаке."
                        } catch {
                            operationMessage = "Файлы в облаке сохранены. Не удалось удалить оригиналы с iPhone: \(error.localizedDescription)"
                            AppLog.record("DELETE_LOCAL_PHOTOS_AFTER_UPLOAD", error: error)
                        }
                        isDeletingLocal = false
                        deleteCandidates = []
                        operationMessage = [pendingUploadMessage, operationMessage]
                            .compactMap { $0 }
                            .filter { !$0.isEmpty }
                            .joined(separator: "\n\n")
                        pendingUploadMessage = nil
                    }
                }
                Button("Оставить оригиналы на iPhone", role: .cancel) {
                    deleteCandidates = []
                    operationMessage = pendingUploadMessage
                    pendingUploadMessage = nil
                }
            } message: {
                Text("Удаление затронет только \(deleteCandidates.count) файлов, загрузка которых завершилась успешно и для которых iOS вернул идентификатор оригинала. Неудачные загрузки не будут удаляться.")
            }
            .alert("MailCloud", isPresented: Binding(
                get: { operationMessage != nil },
                set: { if !$0 { operationMessage = nil } }
            )) {
                Button("OK", role: .cancel) { operationMessage = nil }
            } message: {
                Text(operationMessage ?? "")
            }
        }
    }
}

private struct CloudItemRow: View {
    let item: CloudItem

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: icon)
                .font(.title2)
                .foregroundStyle(item.isDirectory ? .blue : .secondary)
                .frame(width: 34)
            VStack(alignment: .leading, spacing: 3) {
                Text(item.name)
                    .font(.body)
                    .lineLimit(1)
                HStack(spacing: 8) {
                    if !item.isDirectory {
                        Text(ByteCountFormatter.string(fromByteCount: item.size, countStyle: .file))
                    }
                    if let date = item.modifiedAt ?? item.createdAt {
                        Text(date.formatted(date: .abbreviated, time: .shortened))
                    }
                }
                .font(.caption)
                .foregroundStyle(.secondary)
            }
            Spacer()
            if item.isDirectory {
                Image(systemName: "chevron.right")
                    .font(.caption.bold())
                    .foregroundStyle(.tertiary)
            } else {
                Image(systemName: "eye")
                    .font(.caption)
                    .foregroundStyle(.tertiary)
            }
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }

    private var icon: String {
        if item.isDirectory { return "folder.fill" }
        return item.isVideo ? "video.fill" : "photo.fill"
    }
}

private struct CloudMediaPreview: View {
    let item: CloudItem
    @ObservedObject var store: CloudStore
    @Environment(\.dismiss) private var dismiss
    @State private var image: UIImage?
    @State private var player: AVPlayer?
    @State private var loading = true
    @State private var errorText: String?
    @State private var isSavingToPhotos = false
    @State private var saveStatus: String?

    var body: some View {
        NavigationStack {
            Group {
                if loading {
                    ProgressView("Загружаю предпросмотр…")
                } else if let errorText {
                    ContentUnavailableView("Не удалось открыть файл", systemImage: "exclamationmark.triangle", description: Text(errorText))
                } else if item.isVideo, let player {
                    VideoPlayer(player: player)
                        .onAppear { player.play() }
                        .onDisappear { player.pause() }
                        .background(.black)
                } else if let image {
                    GeometryReader { proxy in
                        ScrollView([.horizontal, .vertical]) {
                            Image(uiImage: image)
                                .resizable()
                                .scaledToFit()
                                .frame(maxWidth: proxy.size.width, maxHeight: proxy.size.height)
                        }
                    }
                    .background(.black)
                } else {
                    ContentUnavailableView("Нет предпросмотра", systemImage: "photo")
                }
            }
            .navigationTitle(item.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        Task {
                            isSavingToPhotos = true
                            do {
                                try await store.saveToPhotos(item)
                                saveStatus = "Сохранено в Фото на iPhone."
                            } catch {
                                saveStatus = error.localizedDescription
                                AppLog.record("SAVE_CLOUD_MEDIA_TO_PHOTOS", error: error)
                            }
                            isSavingToPhotos = false
                        }
                    } label: {
                        if isSavingToPhotos { ProgressView() }
                        else { Image(systemName: "square.and.arrow.down") }
                    }
                    .disabled(loading || isSavingToPhotos)
                    .accessibilityLabel("Сохранить в Фото")
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Готово") { dismiss() }
                }
            }
            .overlay(alignment: .bottom) {
                if let saveStatus {
                    Text(saveStatus)
                        .font(.footnote)
                        .padding(12)
                        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12))
                        .padding()
                }
            }
            .task { await loadPreview() }
        }
    }

    private func loadPreview() async {
        do {
            if item.isVideo {
                player = try await store.makeVideoPlayer(for: item)
            } else {
                let data = try await store.downloadData(for: item)
                guard let decoded = UIImage(data: data) else {
                    throw NSError(domain: "MailCloud.Preview", code: 1,
                                  userInfo: [NSLocalizedDescriptionKey: "Формат изображения не поддерживается для предпросмотра."])
                }
                image = decoded
            }
        } catch {
            errorText = error.localizedDescription
            AppLog.record("OPEN_CLOUD_MEDIA", error: error)
        }
        loading = false
    }
}

private struct RadioView: View {
    @ObservedObject var radio: RadioPlayer

    var body: some View {
        NavigationStack {
            VStack(spacing: 24) {
                Spacer()
                ZStack {
                    Circle().fill(Color.blue.opacity(0.12)).frame(width: 180, height: 180)
                    Image(systemName: "waveform")
                        .font(.system(size: 68, weight: .light))
                        .foregroundStyle(.blue)
                }
                Text(radio.currentStation.name)
                    .font(.title2.bold())
                    .multilineTextAlignment(.center)
                Text(radio.statusText)
                    .font(.subheadline)
                    .foregroundStyle(radio.isRecovering ? .orange : .secondary)

                HStack(spacing: 36) {
                    Button { radio.previous() } label: {
                        Image(systemName: "backward.end.fill").font(.title2)
                    }
                    Button {
                        radio.isPlaying ? radio.pause() : radio.play()
                    } label: {
                        Image(systemName: radio.isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 30, weight: .bold))
                            .frame(width: 76, height: 76)
                            .background(.blue, in: Circle())
                            .foregroundStyle(.white)
                    }
                    Button { radio.next() } label: {
                        Image(systemName: "forward.end.fill").font(.title2)
                    }
                }
                .buttonStyle(.plain)
                Spacer()
                List {
                    Section("Радиостанции") {
                        ForEach(Array(RadioPlayer.stations.enumerated()), id: \.element.id) { index, station in
                            Button {
                                radio.selectStation(index)
                            } label: {
                                HStack {
                                    Text(station.name).foregroundStyle(.primary)
                                    Spacer()
                                    if index == radio.currentIndex {
                                        Image(systemName: radio.isPlaying ? "speaker.wave.2.fill" : "pause.circle")
                                            .foregroundStyle(.blue)
                                    }
                                }
                            }
                        }
                    }
                }
                .listStyle(.insetGrouped)
                .frame(maxHeight: 330)
            }
            .padding(.top, 12)
            .navigationTitle("Радио")
        }
    }
}

private struct DuplicatesView: View {
    @ObservedObject var store: CloudStore
    @State private var selectedURLs: Set<String> = []
    @State private var showingDeleteConfirmation = false
    @State private var resultText: String?

    private var selectedItems: [CloudItem] {
        store.duplicateGroups.flatMap(\.files).filter { selectedURLs.contains($0.id) }
    }

    var body: some View {
        NavigationStack {
            Group {
                if store.duplicateGroups.isEmpty && !store.isSearchingDuplicates {
                    ContentUnavailableView(
                        "Поиск дублей",
                        systemImage: "square.on.square",
                        description: Text("Поиск сравнит размер и SHA-256 содержимое файлов в облаке. Ничего не удаляется автоматически.")
                    )
                } else {
                    List {
                        if store.isSearchingDuplicates {
                            Section {
                                HStack {
                                    ProgressView()
                                    Text(store.duplicateStatus).font(.footnote)
                                }
                            }
                        }
                        ForEach(store.duplicateGroups) { group in
                            Section("Совпадение • \(group.files.count) копии") {
                                ForEach(group.files) { item in
                                    Button {
                                        if selectedURLs.contains(item.id) {
                                            selectedURLs.remove(item.id)
                                        } else {
                                            selectedURLs.insert(item.id)
                                        }
                                    } label: {
                                        HStack {
                                            Image(systemName: selectedURLs.contains(item.id) ? "checkmark.circle.fill" : "circle")
                                                .foregroundStyle(selectedURLs.contains(item.id) ? .blue : .secondary)
                                            VStack(alignment: .leading) {
                                                Text(item.name).foregroundStyle(.primary).lineLimit(1)
                                                Text(ByteCountFormatter.string(fromByteCount: item.size, countStyle: .file))
                                                    .font(.caption)
                                                    .foregroundStyle(.secondary)
                                            }
                                        }
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                    .listStyle(.insetGrouped)
                }
            }
            .navigationTitle("Поиск дублей")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        Task {
                            selectedURLs.removeAll()
                            do { try await store.findDuplicates() }
                            catch {
                                resultText = error.localizedDescription
                                AppLog.record("DUPLICATE_SEARCH", error: error)
                            }
                        }
                    } label: {
                        if store.isSearchingDuplicates { ProgressView() }
                        else { Image(systemName: "arrow.clockwise") }
                    }
                    .disabled(store.isSearchingDuplicates)
                }
                ToolbarItem(placement: .bottomBar) {
                    Button(role: .destructive) {
                        showingDeleteConfirmation = true
                    } label: {
                        Label("Удалить выбранные (\(selectedURLs.count))", systemImage: "trash")
                    }
                    .disabled(selectedURLs.isEmpty || store.isSearchingDuplicates)
                }
            }
            .alert("Удалить выбранные копии из облака?", isPresented: $showingDeleteConfirmation) {
                Button("Удалить", role: .destructive) {
                    let candidates = selectedItems
                    Task {
                        let errors = await store.deleteCloudItems(candidates)
                        selectedURLs.removeAll()
                        resultText = errors.isEmpty
                            ? "Удалено файлов: \(candidates.count)."
                            : "Удалено: \(candidates.count - errors.count). Ошибок: \(errors.count).\n" + errors.joined(separator: "\n")
                    }
                }
                Button("Отмена", role: .cancel) {}
            } message: {
                Text("Удаляются только выбранные копии из облака. Файлы в Фото на iPhone не изменяются.")
            }
            .alert("MailCloud", isPresented: Binding(
                get: { resultText != nil },
                set: { if !$0 { resultText = nil } }
            )) {
                Button("OK", role: .cancel) { resultText = nil }
            } message: {
                Text(resultText ?? "")
            }
        }
    }
}

private struct SettingsView: View {
    @ObservedObject var store: CloudStore
    @State private var showingDisconnect = false
    @State private var showingClearLog = false

    var body: some View {
        NavigationStack {
            List {
                Section("Подключение") {
                    LabeledContent("Аккаунт", value: store.email)
                    LabeledContent("Сервер", value: "webdav.cloud.mail.ru")
                    Button(role: .destructive) {
                        showingDisconnect = true
                    } label: {
                        Label("Отключить аккаунт", systemImage: "rectangle.portrait.and.arrow.right")
                    }
                }
                Section("Журнал ошибок") {
                    ShareLink(item: AppLog.fileURL) {
                        Label("Поделиться файлом ошибок", systemImage: "square.and.arrow.up")
                    }
                    Button("Очистить журнал", role: .destructive) {
                        showingClearLog = true
                    }
                }
                Section("О приложении") {
                    LabeledContent("Версия", value: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0")
                    Text("MailCloud iOS • совместная медиатека с Android и ТВ")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Настройки")
            .alert("Отключить аккаунт?", isPresented: $showingDisconnect) {
                Button("Отключить", role: .destructive) { store.disconnect() }
                Button("Отмена", role: .cancel) {}
            } message: {
                Text("Сохранённые данные входа будут удалены из Keychain. Файлы в облаке не удаляются.")
            }
            .alert("Очистить журнал ошибок?", isPresented: $showingClearLog) {
                Button("Очистить", role: .destructive) { AppLog.clear() }
                Button("Отмена", role: .cancel) {}
            } message: {
                Text("Будут удалены только локальные записи диагностики этого приложения.")
            }
        }
    }
}

private extension Optional where Wrapped == String {
    var isNilOrEmpty: Bool { self?.isEmpty ?? true }
}
