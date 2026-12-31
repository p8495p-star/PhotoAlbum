import Foundation

extension WebDAVClient {
    func publishPendingCatalogEvents() async throws {
        try await publishPendingEvent()
    }

    func publishUpsert(_ item: CloudItem, dateTaken: Date? = nil) async throws {
        try await publishPendingEvent()
        let event: [String: Any] = [
            "operation": "UPSERT",
            "url": item.url.absoluteString,
            "name": item.name,
            "is_video": item.isVideo,
            "size": max(0, item.size),
            "modified_at": epochMilliseconds(item.modifiedAt),
            "created_at": epochMilliseconds(item.createdAt),
            "date_taken": epochMilliseconds(dateTaken),
            "date_source": ""
        ]
        try await queueAndPublish(event)
    }

    func publishDelete(_ item: CloudItem) async throws {
        try await publishPendingEvent()
        let event: [String: Any] = [
            "operation": "DELETE",
            "url": item.url.absoluteString,
            "name": item.name,
            "is_video": item.isVideo,
            "size": max(0, item.size),
            "modified_at": epochMilliseconds(item.modifiedAt)
        ]
        try await queueAndPublish(event)
    }

    private func queueAndPublish(_ fields: [String: Any]) async throws {
        let defaults = UserDefaults.standard
        let deviceID = catalogDeviceID()
        let sequenceKey = "mailcloud.sharedCatalog.sequence.\(deviceID)"
        let sequence = Int64(defaults.integer(forKey: sequenceKey)) + 1
        var event = fields
        event["schema"] = 1
        event["device_id"] = deviceID
        event["sequence"] = sequence
        event["occurred_at"] = Int64(Date().timeIntervalSince1970 * 1000)

        let data = try JSONSerialization.data(withJSONObject: event, options: [.sortedKeys])
        defaults.set(data, forKey: pendingKey(deviceID))
        try await publishPendingEvent()
    }

    private func publishPendingEvent() async throws {
        let defaults = UserDefaults.standard
        let deviceID = catalogDeviceID()
        guard let data = defaults.data(forKey: pendingKey(deviceID)),
              let event = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let sequence = event["sequence"] as? Int64 else {
            return
        }

        let root = Self.rootURL
        let catalog = root.appendingPathComponent(".mailcloud-catalog", isDirectory: true)
        let devices = catalog.appendingPathComponent("devices", isDirectory: true)
        let events = catalog.appendingPathComponent("events", isDirectory: true)
        let deviceFolder = devices.appendingPathComponent(deviceID, isDirectory: true)
        let deviceEvents = events.appendingPathComponent(deviceID, isDirectory: true)
        let bucketNumber = max(0, (sequence - 1) / 1000)
        let bucketName = String(format: "%08lld", bucketNumber)
        let bucket = deviceEvents.appendingPathComponent(bucketName, isDirectory: true)

        try await ensureCatalogFolder(catalog, parent: root, name: ".mailcloud-catalog")
        try await ensureCatalogFolder(devices, parent: catalog, name: "devices")
        try await ensureCatalogFolder(events, parent: catalog, name: "events")
        try await ensureCatalogFolder(deviceFolder, parent: devices, name: deviceID)
        try await ensureCatalogFolder(deviceEvents, parent: events, name: deviceID)
        try await ensureCatalogFolder(bucket, parent: deviceEvents, name: bucketName)

        let eventName = String(format: "%020lld.json", sequence)
        let eventURL = bucket.appendingPathComponent(eventName)
        let eventText = String(data: data, encoding: .utf8) ?? ""
        try await uploadText(eventURL, text: eventText, createOnly: true)

        let head: [String: Any] = [
            "schema": 1,
            "device_id": deviceID,
            "latest_sequence": sequence,
            "snapshot_ready": false,
            "catalog_cursors": [String: Int](),
            "updated_at": Int64(Date().timeIntervalSince1970 * 1000)
        ]
        let headData = try JSONSerialization.data(withJSONObject: head, options: [.sortedKeys])
        try await uploadText(
            deviceFolder.appendingPathComponent("head.json"),
            text: String(data: headData, encoding: .utf8) ?? "{}",
            createOnly: false
        )

        defaults.set(Int(sequence), forKey: "mailcloud.sharedCatalog.sequence.\(deviceID)")
        defaults.removeObject(forKey: pendingKey(deviceID))
    }

    private func ensureCatalogFolder(_ folder: URL, parent: URL, name: String) async throws {
        if try await collectionExistsPublic(folder) { return }
        do {
            try await createFolder(parent: parent, name: name)
        } catch {
            if try await collectionExistsPublic(folder) { return }
            throw error
        }
        guard try await collectionExistsPublic(folder) else {
            throw NSError(domain: "MailCloud.Catalog", code: 1,
                          userInfo: [NSLocalizedDescriptionKey: "Не удалось создать каталог синхронизации: \(name)."])
        }
    }

    private func catalogDeviceID() -> String {
        let key = "mailcloud.sharedCatalog.deviceId.\(catalogAccountScope)"
        if let existing = UserDefaults.standard.string(forKey: key), !existing.isEmpty {
            return existing
        }
        let value = UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased()
        UserDefaults.standard.set(value, forKey: key)
        return value
    }

    private func pendingKey(_ deviceID: String) -> String {
        "mailcloud.sharedCatalog.pending.\(deviceID)"
    }

    private func epochMilliseconds(_ date: Date?) -> Int64 {
        guard let date else { return 0 }
        return Int64(date.timeIntervalSince1970 * 1000)
    }
}
