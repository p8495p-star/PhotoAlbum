import Foundation

struct CloudItem: Identifiable, Hashable, Sendable {
    let url: URL
    let name: String
    let isDirectory: Bool
    let isVideo: Bool
    let size: Int64
    let modifiedAt: Date?
    let createdAt: Date?
    let etag: String?

    var id: String { url.absoluteString }
    var mediaDate: Date { createdAt ?? modifiedAt ?? .distantPast }

    static func == (lhs: CloudItem, rhs: CloudItem) -> Bool {
        lhs.url == rhs.url
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(url)
    }
}

struct RemoteMetadata: Sendable {
    let size: Int64
    let modifiedAt: Date?
    let createdAt: Date?
    let etag: String?
}

struct PickedMedia: Identifiable, Sendable {
    let id = UUID()
    let fileURL: URL
    let fileName: String
    let mimeType: String
    let assetIdentifier: String?
}

struct UploadOutcome: Sendable {
    let uploaded: [PickedMedia]
    let failures: [String]
    let catalogWarnings: [String]

    var uploadedCount: Int { uploaded.count }
    var totalCount: Int { uploaded.count + failures.count }
}

struct DuplicateGroup: Identifiable, Sendable {
    let id: String
    let files: [CloudItem]
}

struct FolderLocation: Identifiable, Sendable {
    let id: String
    let url: URL
    let name: String

    init(url: URL, name: String) {
        self.id = url.absoluteString
        self.url = url
        self.name = name
    }
}

struct DAVRawItem {
    var href = ""
    var displayName = ""
    var contentLength: Int64 = 0
    var lastModified = ""
    var creationDate = ""
    var etag = ""
    var isDirectory = false
}

final class DAVMultiStatusParser: NSObject, XMLParserDelegate {
    private(set) var entries: [DAVRawItem] = []
    private var current: DAVRawItem?
    private var activeElement: String?
    private var text = ""

    func parse(_ data: Data) throws -> [DAVRawItem] {
        let parser = XMLParser(data: data)
        parser.shouldResolveExternalEntities = false
        parser.delegate = self
        guard parser.parse() else {
            throw NSError(
                domain: "MailCloud.WebDAV.XML",
                code: 1,
                userInfo: [NSLocalizedDescriptionKey: parser.parserError?.localizedDescription
                    ?? "Не удалось разобрать ответ WebDAV."]
            )
        }
        return entries
    }

    func parser(
        _ parser: XMLParser,
        didStartElement elementName: String,
        namespaceURI: String?,
        qualifiedName qName: String?,
        attributes attributeDict: [String: String] = [:]
    ) {
        let name = localName(elementName, qName)
        if name == "response" {
            current = DAVRawItem()
        } else if name == "collection", current != nil {
            current?.isDirectory = true
        }
        activeElement = name
        text = ""
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) {
        text += string
    }

    func parser(
        _ parser: XMLParser,
        didEndElement elementName: String,
        namespaceURI: String?,
        qualifiedName qName: String?
    ) {
        let name = localName(elementName, qName)
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)

        if current != nil {
            switch name {
            case "href": current?.href = value
            case "displayname": current?.displayName = value
            case "getcontentlength": current?.contentLength = Int64(value) ?? 0
            case "getlastmodified": current?.lastModified = value
            case "creationdate": current?.creationDate = value
            case "getetag": current?.etag = value
            case "response":
                if let finished = current {
                    entries.append(finished)
                }
                current = nil
            default: break
            }
        }
        activeElement = nil
        text = ""
    }

    private func localName(_ elementName: String, _ qName: String?) -> String {
        let value = qName?.isEmpty == false ? qName! : elementName
        return value.split(separator: ":").last.map(String.init) ?? value
    }
}
