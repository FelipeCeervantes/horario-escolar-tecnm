import Foundation
import HorarioShared
import QuickLook
import SwiftUI

// MARK: - Lo que regresa Moodle de una tarea

struct MFile: Decodable, Sendable, Hashable {
    let filename: String
    let fileurl: String
    let filesize: Int?
}

struct Assignment: Decodable, Sendable {
    let id: Int
    let cmid: Int
    let name: String
    let duedate: Int
    let intro: String?
    let introattachments: [MFile]?
    let submissiondrafts: Int
    let requiresubmissionstatement: Int
    let submissionstatement: String?
    let configs: [Config]
    struct Config: Decodable, Sendable { let plugin: String; let subtype: String; let name: String; let value: String }

    private func config(_ plugin: String, _ name: String) -> String? {
        configs.first { $0.subtype == "assignsubmission" && $0.plugin == plugin && $0.name == name }?.value
    }
    var acceptsFiles: Bool { config("file", "enabled") == "1" }
    var maxFiles: Int { Int(config("file", "maxfilesubmissions") ?? "") ?? 1 }
    var maxBytes: Int { Int(config("file", "maxsubmissionsizebytes") ?? "") ?? 0 }
    var fileTypes: String { config("file", "filetypeslist") ?? "" }
}

struct SubmissionStatus: Decodable, Sendable {
    let lastattempt: Last?
    let feedback: Feedback?
    struct Last: Decodable, Sendable {
        let submission: Sub?
        let teamsubmission: Sub?
        let canedit: Bool?
        let locked: Bool?
    }
    struct Sub: Decodable, Sendable {
        let status: String
        let timemodified: Int?
        let plugins: [Plugin]?
    }
    struct Plugin: Decodable, Sendable {
        let type: String
        let fileareas: [Area]?
        struct Area: Decodable, Sendable { let files: [MFile]? }
    }
    struct Feedback: Decodable, Sendable { let gradefordisplay: String? }

    var submission: Sub? { lastattempt?.teamsubmission ?? lastattempt?.submission }
    var files: [MFile] { submission?.plugins?.filter { $0.type == "file" }.flatMap { $0.fileareas ?? [] }.flatMap { $0.files ?? [] } ?? [] }
}

private struct CoursesByField: Decodable, Sendable {
    let courses: [C]
    struct C: Decodable, Sendable { let fullname: String; let categoryname: String?; let contacts: [Contact]? }
    struct Contact: Decodable, Sendable { let fullname: String }
}
private struct Warning: Decodable, Sendable { let message: String? }
private struct AssignList: Decodable, Sendable {
    let courses: [C]
    struct C: Decodable, Sendable { let assignments: [Assignment] }
}
private struct Uploaded: Decodable, Sendable { let itemid: Int }

/// Lo que se necesita para mostrar una tarea y su portada.
struct AssignmentInfo: Sendable {
    let assignment: Assignment
    let status: SubmissionStatus
    let teachers: String
    let career: String
}

extension TecTlajo {
    static func info(_ token: String, assignID: Int, courseID: Int) async throws -> AssignmentInfo {
        async let list: AssignList = call(token, "mod_assign_get_assignments", [("courseids[0]", "\(courseID)")])
        async let status: SubmissionStatus = call(token, "mod_assign_get_submission_status", [("assignid", "\(assignID)")])
        async let course: CoursesByField = call(token, "core_course_get_courses_by_field", [("field", "id"), ("value", "\(courseID)")])
        guard let a = try await list.courses.flatMap(\.assignments).first(where: { $0.id == assignID }) else {
            throw APIError(errorDescription: "Esta tarea ya no está disponible en TecTlajo")
        }
        let c = try? await course.courses.first
        return AssignmentInfo(assignment: a, status: try await status,
                              teachers: c?.contacts?.map(\.fullname).joined(separator: ", ") ?? "",
                              career: c?.categoryname ?? "")
    }

    /// Descarga un archivo de la plataforma (necesita el token) para verlo en la app.
    /// Se guarda en caché por archivo: la segunda vez abre al instante.
    static func download(_ token: String, _ file: MFile) async throws -> URL {
        // Carpeta estable por dirección del archivo (djb2), para no mezclar dos archivos con el mismo nombre.
        let key = file.fileurl.utf8.reduce(UInt64(5381)) { ($0 &* 33) &+ UInt64($1) }
        let folder = URL.cachesDirectory.appending(path: "tectlajo/\(key)")
        let dest = folder.appending(path: file.filename)
        if FileManager.default.fileExists(atPath: dest.path()) { return dest }
        var c = URLComponents(string: file.fileurl)!
        c.queryItems = (c.queryItems ?? []) + [URLQueryItem(name: "token", value: token)]
        let (tmp, resp) = try await URLSession.shared.download(from: c.url!)
        // Si el token venció, Moodle regresa una página de error en lugar del archivo.
        if (resp as? HTTPURLResponse)?.mimeType == "application/json" {
            _ = try check(try Data(contentsOf: tmp))
        }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? FileManager.default.removeItem(at: dest)
        try FileManager.default.moveItem(at: tmp, to: dest)
        return dest
    }

    /// Sube los archivos a un borrador, los guarda como la entrega y, si la tarea lo pide, la manda a calificar.
    /// Lo que se suba reemplaza los archivos que ya estaban en la entrega.
    static func submit(_ token: String, assignment a: Assignment, files: [URL], acceptStatement: Bool) async throws {
        let boundary = "horario-\(UUID().uuidString)"
        var body = Data()
        func field(_ name: String, _ value: String) {
            body.append("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(name)\"\r\n\r\n\(value)\r\n".data(using: .utf8)!)
        }
        field("token", token)
        field("filearea", "draft")
        field("itemid", "0")
        for (i, url) in files.enumerated() {
            let name = url.lastPathComponent.replacingOccurrences(of: "\"", with: "")
            body.append("--\(boundary)\r\nContent-Disposition: form-data; name=\"file_\(i + 1)\"; filename=\"\(name)\"\r\nContent-Type: application/octet-stream\r\n\r\n".data(using: .utf8)!)
            body.append(try Data(contentsOf: url))
            body.append("\r\n".data(using: .utf8)!)
        }
        body.append("--\(boundary)--\r\n".data(using: .utf8)!)

        var req = URLRequest(url: URL(string: site + "/webservice/upload.php")!)
        req.httpMethod = "POST"
        req.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        let data = try check(try await URLSession.shared.upload(for: req, from: body).0)
        guard let item = try JSONDecoder().decode([Uploaded].self, from: data).first?.itemid else {
            throw APIError(errorDescription: "TecTlajo no recibió el archivo")
        }

        let saved: [Warning] = try await call(token, "mod_assign_save_submission",
                                               [("assignmentid", "\(a.id)"), ("plugindata[files_filemanager]", "\(item)")])
        if let w = saved.first { throw APIError(errorDescription: w.message ?? "TecTlajo no guardó la entrega") }
        // Con "requiere confirmar envío", lo guardado queda como borrador hasta mandarlo a calificar.
        if a.submissiondrafts == 1 {
            let sent: [Warning] = try await call(token, "mod_assign_submit_for_grading",
                                                  [("assignmentid", "\(a.id)"), ("acceptsubmissionstatement", acceptStatement ? "1" : "0")])
            if let w = sent.first { throw APIError(errorDescription: w.message ?? "TecTlajo no envió la tarea") }
        }
    }
}

// MARK: - Vista previa de archivos
// .quickLookPreview de SwiftUI no está disponible al compilar con xtool, y presentarlo como .sheet desde la
// pantalla de la tarea (que ya tiene otra hoja) hacía que no apareciera hasta salir. Se presenta con UIKit
// encima de lo que esté en pantalla.

private final class PreviewController: QLPreviewController, @preconcurrency QLPreviewControllerDataSource {
    let url: URL
    init(url: URL) {
        self.url = url
        super.init(nibName: nil, bundle: nil)
        dataSource = self
    }
    required init?(coder: NSCoder) { fatalError() }
    func numberOfPreviewItems(in controller: QLPreviewController) -> Int { 1 }
    func previewController(_ controller: QLPreviewController, previewItemAt index: Int) -> QLPreviewItem { url as NSURL }
}

/// Abre el archivo (PDF, imagen, Word…) con la vista previa de iOS.
@MainActor
func showPreview(_ url: URL) {
    var top = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        .flatMap(\.windows).first { $0.isKeyWindow }?.rootViewController
    while let next = top?.presentedViewController { top = next }
    top?.present(PreviewController(url: url), animated: true)
}

/// Un archivo de TecTlajo: lo descarga con indicador de carga y lo abre.
struct FileRow: View {
    @EnvironmentObject var store: Store
    let file: MFile
    var icon = "doc"
    var title: String?          // para mostrar otro nombre (p. ej. el de una página de Moodle en vez de "index.html")
    @State private var loading = false
    @State private var failed: String?

    var body: some View {
        Button {
            guard let t = store.tecTlajo?.token else { return }
            loading = true
            failed = nil
            Task {
                do { showPreview(try await TecTlajo.download(t, file)) } catch { failed = error.localizedDescription }
                loading = false
            }
        } label: {
            HStack {
                Label(title ?? file.filename, systemImage: icon).foregroundStyle(Theme.ink)
                Spacer()
                if loading { ProgressView() }
            }
        }
        .disabled(loading)
        if let failed {
            Text(failed).font(.caption).foregroundStyle(Theme.danger)
        }
    }
}

/// Texto plano de las indicaciones (Moodle las guarda en HTML).
/// Sin WebKit a propósito: el importador HTML de NSAttributedString gira el run loop y, llamado mientras
/// SwiftUI dibuja la pantalla, tumbaba la app al abrir una tarea.
func plainText(_ html: String) -> String {
    // Limpiar el HTML son ocho pasadas de expresiones regulares y las pantallas lo piden en cada redibujo:
    // se recuerda el resultado de los últimos textos.
    if let hit = plainCache.object(forKey: html as NSString) { return hit as String }
    let out = cleanHTML(html)
    plainCache.setObject(out as NSString, forKey: html as NSString)
    return out
}

nonisolated(unsafe) private let plainCache: NSCache<NSString, NSString> = {
    let c = NSCache<NSString, NSString>()
    c.countLimit = 300
    return c
}()

private func cleanHTML(_ html: String) -> String {
    var s = html
    // Lo que en HTML es un salto de línea o un renglón de lista.
    s = s.replacingOccurrences(of: #"(?i)<br\s*/?>|</(p|div|li|h[1-6]|tr)>"#, with: "\n", options: .regularExpression)
    s = s.replacingOccurrences(of: #"(?i)<li[^>]*>"#, with: "• ", options: .regularExpression)
    s = s.replacingOccurrences(of: #"(?is)<(script|style)[^>]*>.*?</\1>"#, with: "", options: .regularExpression)
    s = s.replacingOccurrences(of: #"<[^>]*>"#, with: "", options: .regularExpression)
    s = decodeEntities(s)
    s = s.replacingOccurrences(of: #"[ \t\x{A0}]+"#, with: " ", options: .regularExpression)
    s = s.replacingOccurrences(of: #" *\n *"#, with: "\n", options: .regularExpression)
    s = s.replacingOccurrences(of: #"\n{3,}"#, with: "\n\n", options: .regularExpression)
    return s.trimmingCharacters(in: .whitespacesAndNewlines)
}

private let namedEntities: [String: String] = [
    "nbsp": " ", "amp": "&", "lt": "<", "gt": ">", "quot": "\"", "apos": "'",
    "aacute": "á", "eacute": "é", "iacute": "í", "oacute": "ó", "uacute": "ú", "ntilde": "ñ", "uuml": "ü",
    "Aacute": "Á", "Eacute": "É", "Iacute": "Í", "Oacute": "Ó", "Uacute": "Ú", "Ntilde": "Ñ", "Uuml": "Ü",
    "iquest": "¿", "iexcl": "¡", "laquo": "«", "raquo": "»", "ndash": "–", "mdash": "—", "hellip": "…",
    "ldquo": "“", "rdquo": "”", "lsquo": "‘", "rsquo": "’", "deg": "°", "bull": "•",
]

/// &amp;, &aacute;, &#243; y &#xF3; → su carácter. Lo desconocido se deja tal cual.
private func decodeEntities(_ s: String) -> String {
    guard s.contains("&") else { return s }
    var out = ""
    var rest = Substring(s)
    while let amp = rest.firstIndex(of: "&") {
        out += rest[..<amp]
        let after = rest[rest.index(after: amp)...]
        if let semi = after.prefix(10).firstIndex(of: ";") {
            let name = after[..<semi]
            var char: String?
            if name.hasPrefix("#x") || name.hasPrefix("#X") {
                char = UInt32(name.dropFirst(2), radix: 16).flatMap(Unicode.Scalar.init).map { String($0) }
            } else if name.hasPrefix("#") {
                char = UInt32(name.dropFirst()).flatMap(Unicode.Scalar.init).map { String($0) }
            } else {
                char = namedEntities[String(name)]
            }
            if let char {
                out += char
                rest = after[after.index(after: semi)...]
                continue
            }
        }
        out += "&"
        rest = after
    }
    return out + rest
}

// MARK: - Pantalla de la tarea

struct AssignmentView: View {
    @EnvironmentObject var store: Store
    let task: TaskItem
    @State private var info: AssignmentInfo?
    @State private var error: String?
    @State private var submitting = false
    @Environment(\.openURL) private var openURL

    private func load() async {
        guard let t = store.tecTlajo?.token, let a = task.assignID, let c = task.courseID else { return }
        do {
            info = try await TecTlajo.info(t, assignID: a, courseID: c)
            error = nil
        } catch {
            self.error = error.localizedDescription
        }
    }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 8) {
                    if let c = task.course {
                        Text(c).font(.subheadline.weight(.semibold)).foregroundStyle(Theme.primary)
                    }
                    Text(task.title).font(.title2.bold()).foregroundStyle(Theme.ink)
                    HStack(spacing: 8) {
                        // Desde "Mis materias" la tarea puede no tener fecha guardada: se usa la de la plataforma.
                        let due: Date? = info.map { $0.assignment.duedate > 0 ? Date(timeIntervalSince1970: TimeInterval($0.assignment.duedate)) : nil } ?? task.due
                        if let due { Label("Entrega: " + TaskRow.dueText(due), systemImage: "clock") }
                        else { Label("Sin fecha de entrega", systemImage: "clock") }
                        if let s = info?.status.submission?.status {
                            Text(statusText(s)).fontWeight(.semibold)
                                .padding(.horizontal, 8).padding(.vertical, 3)
                                .background(statusColor(s).opacity(0.14), in: Capsule())
                                .foregroundStyle(statusColor(s))
                        }
                    }
                    .font(.caption)
                    .foregroundStyle(!task.done && task.due < .now ? Theme.danger : Theme.inkSoft)
                    if let g = info?.status.feedback?.gradefordisplay, !g.isEmpty {
                        Label("Calificación: \(plainText(g))", systemImage: "star.fill").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.ink)
                    }
                }
                .padding(.vertical, 4)
            }
            .listRowBackground(Theme.card)

            if let error {
                Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(Theme.warn).listRowBackground(Theme.card)
            }

            if let a = info?.assignment {
                if let intro = a.intro, !plainText(intro).isEmpty {
                    Section("Indicaciones") {
                        Text(plainText(intro)).textSelection(.enabled).foregroundStyle(Theme.ink)
                    }
                    .listRowBackground(Theme.card)
                }
                if let files = a.introattachments, !files.isEmpty {
                    Section("Archivos del maestro") {
                        ForEach(files, id: \.self) { FileRow(file: $0) }
                    }
                    .listRowBackground(Theme.card)
                }
                Section("Tu entrega") {
                    let sent = info?.status.files ?? []
                    if sent.isEmpty {
                        Text("Todavía no has subido archivos.").foregroundStyle(Theme.inkSoft)
                    }
                    ForEach(sent, id: \.self) { FileRow(file: $0, icon: "doc.fill") }
                    if a.acceptsFiles {
                        if info?.status.lastattempt?.canedit == false {
                            Text("La tarea ya no acepta cambios.").font(.caption).foregroundStyle(Theme.inkSoft)
                        } else {
                            Button { submitting = true } label: {
                                Label(sent.isEmpty ? "Agregar entrega" : "Cambiar entrega", systemImage: "square.and.arrow.up")
                                    .frame(maxWidth: .infinity).fontWeight(.semibold)
                            }
                            .buttonStyle(.borderedProminent)
                            .listRowBackground(Color.clear)
                        }
                    } else {
                        Text("Esta tarea no recibe archivos desde la plataforma.").font(.caption).foregroundStyle(Theme.inkSoft)
                    }
                }
                .listRowBackground(Theme.card)
            } else if error == nil {
                ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            }

            if let link = task.link.flatMap(URL.init(string:)) {
                Button("Abrir en TecTlajo", systemImage: "safari") { openURL(link) }.listRowBackground(Theme.card)
            }
        }
        .scrollContentBackground(.hidden)
        .background(Theme.paper)
        .navigationTitle("Tarea")
        .navigationBarTitleDisplayMode(.inline)
        .task { await load() }
        .refreshable { await load() }
        .sheet(isPresented: $submitting) {
            if let info {
                SubmitView(task: task, info: info) {
                    Task { await load(); try? await store.syncTecTlajo() }
                }
            }
        }
    }

    private func statusText(_ s: String) -> String {
        ["submitted": "Entregada", "draft": "Borrador", "new": "Sin entregar", "reopened": "Reabierta"][s] ?? s
    }
    private func statusColor(_ s: String) -> Color {
        s == "submitted" ? Theme.primary : s == "draft" ? Theme.warn : Theme.inkSoft
    }
}
