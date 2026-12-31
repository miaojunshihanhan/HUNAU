import Foundation
import Combine
import SwiftUI
import UniformTypeIdentifiers

nonisolated extension String {
    var serviceTrim: String { trimmingCharacters(in: .whitespacesAndNewlines) }
    var campusMobile: Bool { serviceTrim.range(of: #"^1[3-9][0-9]{9}$"#, options: .regularExpression) != nil }
}

nonisolated struct ServiceMessage: LocalizedError {
    let message: String
    init(_ message: String) { self.message = String(message.prefix(160)) }
    var errorDescription: String? { message }
}

nonisolated enum SchoolDate {
    static let calendar = CampusClock.calendar
    static var millis: Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    static func formatter(_ format: String) -> DateFormatter {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.calendar = calendar
        f.timeZone = calendar.timeZone
        f.dateFormat = format
        f.isLenient = false
        return f
    }
    static func parse(_ raw: String) -> Date? {
        if let ms = Int64(raw.serviceTrim) {
            guard (-62_135_596_800_000...253_402_300_799_999).contains(ms) else { return nil }
            return Date(timeIntervalSince1970: Double(ms) / 1000)
        }
        let value = raw.serviceTrim.replacingOccurrences(of: "/", with: "-").replacingOccurrences(of: "T", with: " ")
        if !value.contains(" ") { return CampusClock.date(value) }
        for pattern in ["yyyy-MM-dd HH:mm", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm:ss.SSS"] {
            if let date = formatter(pattern).date(from: value) { return date }
        }
        let iso = ISO8601DateFormatter()
        if let date = iso.date(from: raw) { return date }
        iso.formatOptions.insert(.withFractionalSeconds)
        return iso.date(from: raw)
    }
    static func text(_ date: Date, day: Bool = false) -> String {
        CampusClock.format(date, day ? "yyyy-MM-dd" : "yyyy-MM-dd HH:mm")
    }
    static func display(_ raw: String, day: Bool = false) -> String {
        parse(raw).map { text($0, day: day) } ?? raw
    }
}

nonisolated struct ServiceFile: Sendable {
    let name: String
    let mime: String
    let data: Data

    static func load(_ url: URL, accept: String = "") async throws -> Self {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let mime = UTType(filenameExtension: url.pathExtension)?.preferredMIMEType ?? "application/octet-stream"
        let rules = accept.lowercased().split(separator: ",").map { String($0).serviceTrim }.filter { !$0.isEmpty }
        guard rules.isEmpty || rules.contains(where: {
            if $0.hasPrefix(".") { return url.lastPathComponent.lowercased().hasSuffix($0) }
            return $0 == "*/*" || mime == $0 || ($0.hasSuffix("/*") && mime.hasPrefix(String($0.dropLast())))
        }) else { throw ServiceMessage("请选择符合要求的附件") }
        let data = try Data(contentsOf: url)
        guard !data.isEmpty else { throw ServiceMessage("附件内容为空") }
        return Self(name: url.lastPathComponent, mime: mime, data: data)
    }
}

nonisolated struct ServiceBody: Sendable {
    let data: Data
    let type: String

    static func form(_ fields: [String: String]) -> Self {
        let text = fields.sorted { $0.key < $1.key }.map { "\($0.key.queryValue)=\($0.value.queryValue)" }.joined(separator: "&")
        return Self(data: Data(text.utf8), type: "application/x-www-form-urlencoded")
    }

    static func multipart(_ fields: [String: String], key: String, file: ServiceFile?) -> Self {
        let boundary = UUID().uuidString
        var data = Data()
        func append(_ text: String) { data.append(contentsOf: text.utf8) }
        func quote(_ s: String) -> String {
            s.replacingOccurrences(of: "\r", with: "%0D").replacingOccurrences(of: "\n", with: "%0A")
                .replacingOccurrences(of: "\"", with: "%22")
        }
        for (name, value) in fields.sorted(by: { $0.key < $1.key }) {
            append("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(quote(name))\"\r\n\r\n\(value)\r\n")
        }
        if let file {
            append("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(key)\"; filename=\"\(quote(file.name))\"\r\n")
            append("Content-Type: \(file.mime)\r\n\r\n")
            data.append(file.data)
            append("\r\n")
        }
        append("--\(boundary)--\r\n")
        return Self(data: data, type: "multipart/form-data; boundary=\(boundary)")
    }
}

@MainActor final class ServiceAction: ObservableObject {
    @Published private(set) var busy = false
    @Published var message = ""
    @Published var failure = ""

    func run(_ operation: @escaping @MainActor () async throws -> Void) {
        guard !busy else { return }
        busy = true
        failure = ""
        message = ""
        Task {
            defer { busy = false }
            do { try await operation() }
            catch is CancellationError {}
            catch { failure = error.localizedDescription }
        }
    }
}

struct ServiceFeedback: View {
    @ObservedObject var action: ServiceAction
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if action.busy { ProgressView().frame(maxWidth: .infinity) }
            if !action.message.isEmpty { Text(action.message).foregroundStyle(HUNAUColors.primary) }

        }
    }
}

extension View {
    // 在页面或弹窗根节点监听，列表项滚出屏幕后仍能收到错误提示。
    func serviceFailure(_ failure: String) -> some View {
        modifier(ServiceFailureBanner(failure: failure))
    }
}

private struct ServiceFailureBanner: ViewModifier {
    let failure: String
    @State private var feedback: CampusFeedback?
    func body(content: Content) -> some View {
        content.onChange(of: failure) { value in
            if !value.isEmpty { feedback = CampusFeedback(value,.failure) }
        }.campusFeedback($feedback)
    }
}

struct ServiceSection<Content: View>: View {
    let title: String
    @ViewBuilder let content: () -> Content
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if !title.isEmpty { Text(title).font(HUNAUTypography.titleMedium) }
            content()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16).campusGlass()
    }
}

struct ServiceDateButton: View {
    let title: String
    let raw: String
    var time = true
    let save: (Date) -> Void
    @State private var date: Date?
    @State private var showing = false
    var body: some View {
        Button {
            date = SchoolDate.parse(raw)
            showing = true
        } label: {
            LabeledContent(title, value: raw.or("请选择")).frame(minHeight: 44)
        }
        .sheet(isPresented: $showing) {
            CampusDateTimePicker(value: $date, withTime: time, title: title, onCancel: { showing = false }) {
                showing = false
                save($0)
            }
            .environment(\.timeZone, SchoolDate.calendar.timeZone)
        }
    }
}
