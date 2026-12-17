import Foundation
import HorarioShared
import SwiftUI

// MARK: - Lo que regresa Moodle de un curso

struct CourseSection: Decodable, Sendable, Identifiable {
    let id: Int
    let name: String
    let summary: String?
    let modules: [Module]
}

struct Module: Decodable, Sendable, Identifiable {
    let id: Int                 // cmid
    let name: String
    let modname: String
    let instance: Int?
    let url: String?
    let description: String?
    let uservisible: Bool?
    let availabilityinfo: String?
    let contents: [Content]?
    struct Content: Decodable, Sendable {
        let filename: String?
        let fileurl: String?
        let filesize: Int?
        let type: String?
    }
    /// Archivos descargables del módulo (recurso, carpeta, página).
    var files: [MFile] {
        (contents ?? []).compactMap { c in
            guard c.type == "file", let n = c.filename, let u = c.fileurl else { return nil }
            return MFile(filename: n, fileurl: u, filesize: c.filesize)
        }
    }
}

struct GradeItems: Decodable, Sendable {
    let usergrades: [U]
    struct U: Decodable, Sendable { let gradeitems: [Item] }
    struct Item: Decodable, Sendable, Identifiable {
        let id: Int
        let itemname: String?
        let itemtype: String
        let gradeformatted: String?
        let percentageformatted: String?
    }
}

struct Discussions: Decodable, Sendable {
    let discussions: [D]
    struct D: Decodable, Sendable, Identifiable {
        let id: Int
        let discussion: Int
        let name: String
        let message: String
        let userfullname: String?
        let created: Int
        let numreplies: Int?
        let pinned: Bool?
    }
}

struct Posts: Decodable, Sendable {
    let posts: [P]
    struct P: Decodable, Sendable, Identifiable {
        let id: Int
        let subject: String
        let message: String
        let timecreated: Int
        let parentid: Int?
        let author: Author?
        let attachments: [Attachment]?
        let capabilities: Caps?
        struct Author: Decodable, Sendable { let fullname: String? }
        struct Attachment: Decodable, Sendable { let filename: String; let url: String }
        struct Caps: Decodable, Sendable { let reply: Bool? }
    }
}

private struct CanAdd: Decodable, Sendable { let status: Bool }
private struct NewPost: Decodable, Sendable { let postid: Int? }
private struct NewDiscussion: Decodable, Sendable { let discussionid: Int? }

extension TecTlajo {
    /// El texto del alumno como HTML sencillo (Moodle guarda los mensajes en HTML).
    static func html(_ text: String) -> String {
        let esc = text.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
        return esc.components(separatedBy: "\n").map { "<p>\($0)</p>" }.joined()
    }
}

/// Las imágenes (<img>) de un texto de Moodle, listas para descargarse con la sesión del alumno:
/// la plataforma solo las entrega por webservice/pluginfile.php con el token.
nonisolated(unsafe) private let imgRegex = try! NSRegularExpression(pattern: #"<img[^>]*\ssrc\s*=\s*["']([^"']+)["']"#, options: .caseInsensitive)

func htmlImages(_ html: String, token: String?) -> [URL] {
    guard let token, html.contains("<img") else { return [] }
    return imgRegex.matches(in: html, range: NSRange(html.startIndex..., in: html)).compactMap { m in
        guard let r = Range(m.range(at: 1), in: html) else { return nil }
        var s = html[r].replacingOccurrences(of: "&amp;", with: "&")
        guard s.hasPrefix("http") else { return nil }
        // Con "/" al final: si no, "https://ead.tlajomulco.tecnm.mx.otro.com" también pasaría y se llevaría el token.
        if s.hasPrefix(TecTlajo.site + "/") && s.contains("/pluginfile.php") {
            if !s.contains("/webservice/pluginfile.php") { s = s.replacingOccurrences(of: "/pluginfile.php", with: "/webservice/pluginfile.php") }
            s += (s.contains("?") ? "&" : "?") + "token=" + token
        }
        return URL(string: s)
    }
}

/// Texto de Moodle con sus imágenes (banners y portaditas que pone el maestro).
struct HTMLBlock: View {
    @EnvironmentObject var store: Store
    let html: String
    var font: Font = .subheadline
    var color: Color = Theme.ink

    var body: some View {
        let text = plainText(html)
        VStack(alignment: .leading, spacing: 8) {
            ForEach(htmlImages(html, token: store.tecTlajo?.token), id: \.self) { url in
                AsyncImage(url: url) { phase in
                    switch phase {
                    case .success(let img):
                        img.resizable().scaledToFit().frame(maxWidth: .infinity)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    case .failure:
                        EmptyView()
                    default:
                        RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Theme.paper).frame(height: 120)
                            .overlay { ProgressView() }
                    }
                }
            }
            if !text.isEmpty {
                Text(text).font(font).foregroundStyle(color).textSelection(.enabled)
            }
        }
    }
}

/// "hace 2 días", "ayer 18:05"… para fechas de Moodle.
private func when(_ t: Int) -> String {
    Date(timeIntervalSince1970: TimeInterval(t)).formatted(.relative(presentation: .named))
}

// MARK: - Cursos ocultos y de otros semestres

/// Para mover cursos entre "Mis materias" y "Otros cursos" (la plataforma muestra también los de semestres pasados).
struct OtherCoursesView: View {
    @EnvironmentObject var store: Store

    var body: some View {
        let mine = Set(store.myCourses.map(\.id))
        List {
            Section {
                ForEach(store.tecCourses) { c in
                    Toggle(isOn: Binding(get: { mine.contains(c.id) }, set: { store.setInMyCourses(c, $0) })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(c.name).foregroundStyle(Theme.ink)
                            Text(c.current ? "En curso" : "De otro periodo").font(.caption).foregroundStyle(Theme.inkSoft)
                        }
                    }
                }
            } footer: {
                Text("Activa solo las materias que llevas este semestre. Sus tareas son las que aparecen en Tareas.")
            }
            .listRowBackground(Theme.card)
        }
        .scrollContentBackground(.hidden)
        .background(Theme.paper)
        .navigationTitle("Cursos de TecTlajo")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - Buscar e inscribirse

/// Lo que regresa core_course_search_courses.
struct FoundCourses: Decodable, Sendable {
    let courses: [C]
    struct C: Decodable, Identifiable, Sendable {
        let id: Int
        let fullname: String
        let categoryname: String?
        let contacts: [Contact]?
        let enrollmentmethods: [String]?
        struct Contact: Decodable, Sendable { let fullname: String }
        /// "self" = el alumno se puede inscribir solo (con o sin clave del maestro).
        var selfEnrol: Bool { enrollmentmethods?.contains("self") == true }
    }
}
private struct EnrolMethod: Decodable, Sendable { let id: Int; let type: String }
private struct SelfInfo: Decodable, Sendable { let id: Int; let enrolpassword: String? }   // enrolpassword solo viene si pide clave
private struct EnrolResult: Decodable, Sendable {
    let status: Bool
    let warnings: [W]?
    struct W: Decodable, Sendable { let message: String? }
}

extension TecTlajo {
    /// Busca por clave ("SCC-1014") o por nombre, como la barra de búsqueda de la plataforma.
    static func search(_ token: String, _ text: String) async throws -> [FoundCourses.C] {
        let r: FoundCourses = try await call(token, "core_course_search_courses",
                                             [("criterianame", "search"), ("criteriavalue", text), ("page", "0"), ("perpage", "30")])
        return r.courses
    }

    /// nil = listo. "clave" = la materia pide la clave de inscripción y no se mandó.
    static func enrol(_ token: String, courseID: Int, key: String?) async throws -> String? {
        let methods: [EnrolMethod] = try await call(token, "core_enrol_get_course_enrolment_methods", [("courseid", "\(courseID)")])
        guard let m = methods.first(where: { $0.type == "self" }) else {
            throw APIError(errorDescription: "Esta materia no permite inscribirse desde la app. Pídele al maestro que te inscriba.")
        }
        let info: SelfInfo = try await call(token, "enrol_self_get_instance_info", [("instanceid", "\(m.id)")])
        if info.enrolpassword != nil && (key ?? "").isEmpty { return "clave" }
        var params = [("courseid", "\(courseID)"), ("instanceid", "\(m.id)")]
        if let key, !key.isEmpty { params.append(("password", key)) }
        let r: EnrolResult = try await call(token, "enrol_self_enrol_user", params)
        if !r.status {
            throw APIError(errorDescription: r.warnings?.first?.message.map(plainText) ?? "TecTlajo no te inscribió. Revisa la clave.")
        }
        return nil
    }
}

struct CourseSearchView: View {
    @EnvironmentObject var store: Store
    @State private var query = ""
    @State private var results: [FoundCourses.C]?
    @State private var searching = false
    @State private var error: String?
    @State private var busy: Int?                       // id del curso que se está inscribiendo
    @State private var askKey: FoundCourses.C?
    @State private var key = ""
    @State private var done: String?

    private func search() {
        let q = query.trimmingCharacters(in: .whitespaces)
        guard q.count >= 2, let t = store.tecTlajo?.token else { return }
        searching = true
        error = nil
        Task {
            do { results = try await TecTlajo.search(t, q) } catch { self.error = error.localizedDescription }
            searching = false
        }
    }

    private func enrol(_ c: FoundCourses.C, key: String? = nil) {
        guard let t = store.tecTlajo?.token else { return }
        busy = c.id
        error = nil
        Task {
            do {
                if try await TecTlajo.enrol(t, courseID: c.id, key: key) == "clave" {
                    self.key = ""
                    askKey = c
                } else {
                    try? await store.syncTecTlajo()
                    // Que salga en "Mis materias" aunque Moodle no la marque en curso.
                    if let mine = store.tecCourses.first(where: { $0.id == c.id }) { store.setInMyCourses(mine, true) }
                    done = "Ya estás inscrito en \(TecTlajo.shortName(c.fullname)). Aparece en Mis materias."
                }
            } catch {
                self.error = error.localizedDescription
            }
            busy = nil
        }
    }

    var body: some View {
        let enrolled = Set(store.tecCourses.map(\.id))
        List {
            if let error {
                Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(Theme.warn).listRowBackground(Theme.card)
            }
            if searching {
                ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            } else if let results {
                if results.isEmpty {
                    Text("No encontré materias con «\(query)».").foregroundStyle(Theme.inkSoft).listRowBackground(Theme.card)
                }
                ForEach(results) { c in
                    HStack(spacing: 12) {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(TecTlajo.shortName(c.fullname)).font(.headline).foregroundStyle(Theme.ink)
                            Text([c.categoryname, c.contacts?.first?.fullname].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · "))
                                .font(.caption).foregroundStyle(Theme.inkSoft).lineLimit(2)
                        }
                        Spacer(minLength: 8)
                        if enrolled.contains(c.id) {
                            Label("Inscrito", systemImage: "checkmark.circle.fill").labelStyle(.iconOnly)
                                .foregroundStyle(Theme.primary).accessibilityLabel("Ya estás inscrito")
                        } else if busy == c.id {
                            ProgressView()
                        } else if c.selfEnrol {
                            Button("Inscribirme") { enrol(c) }
                                .buttonStyle(.bordered).controlSize(.small).disabled(busy != nil)
                        } else {
                            Text("Te inscribe\nel maestro").font(.caption2).multilineTextAlignment(.trailing).foregroundStyle(Theme.inkSoft)
                        }
                    }
                    .padding(.vertical, 2)
                    .listRowBackground(Theme.card)
                }
            } else {
                ContentUnavailableView("Busca una materia", systemImage: "magnifyingglass",
                                       description: Text("Escribe la clave (por ejemplo SCC-1014) o el nombre de la materia."))
                    .listRowBackground(Color.clear)
            }
        }
        .scrollContentBackground(.hidden)
        .background(Theme.paper)
        .navigationTitle("Inscribirme")
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Clave o nombre de la materia")
        .onSubmit(of: .search) { search() }
        .alert("Clave de inscripción", isPresented: Binding(get: { askKey != nil }, set: { if !$0 { askKey = nil } }), presenting: askKey) { c in
            SecureField("Clave", text: $key)
            Button("Inscribirme") { enrol(c, key: key) }
            Button("Cancelar", role: .cancel) {}
        } message: { _ in
            Text("Esta materia pide la clave que da el maestro.")
        }
        .alert(done ?? "", isPresented: Binding(get: { done != nil }, set: { if !$0 { done = nil } })) {
            Button("OK") {}
        }
    }
}

// MARK: - Pantalla de la materia

struct CourseView: View {
    @EnvironmentObject var store: Store
    let course: TecCourse
    @State private var sections: [CourseSection]?
    @State private var error: String?
    @State private var openTask: TaskItem?
    @State private var showDone = false
    @Environment(\.openURL) private var openURL

    private var tasks: [TaskItem] { store.tasks.filter { $0.courseID == course.id }.sorted { $0.due < $1.due } }

    private func load() async {
        guard let t = store.tecTlajo?.token else { return }
        do {
            sections = try await TecTlajo.call(t, "core_course_get_contents", [("courseid", "\(course.id)")])
            error = nil
        } catch {
            self.error = error.localizedDescription
        }
    }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 4) {
                    Text(course.name).font(.title2.bold()).foregroundStyle(Theme.ink)
                    if !course.category.isEmpty { Text(course.category).font(.subheadline).foregroundStyle(Theme.inkSoft) }
                }
                NavigationLink { GradesView(course: course) } label: {
                    Label("Calificaciones", systemImage: "star.circle").foregroundStyle(Theme.ink)
                }
            }
            .listRowBackground(Theme.card)

            let pending = tasks.filter { !$0.done }
            let done = tasks.filter(\.done)
            if !tasks.isEmpty {
                Section {
                    ForEach(pending + (showDone ? done : [])) { t in
                        TaskRow(task: t, subject: nil) {}
                            .contentShape(Rectangle())
                            .onTapGesture { openTask = t }
                    }
                    if !done.isEmpty {
                        Button(showDone ? "Ocultar entregadas" : "Ver entregadas (\(done.count))") { withAnimation { showDone.toggle() } }
                            .font(.subheadline)
                    }
                } header: {
                    Text("Trabajos")
                }
                .listRowBackground(Theme.card)
            }

            if let error {
                Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(Theme.warn).listRowBackground(Theme.card)
            }

            if let sections {
                ForEach(sections.filter { s in !s.modules.isEmpty || !plainText(s.summary ?? "").isEmpty || (s.summary ?? "").contains("<img") }) { s in
                    Section {
                        if let sum = s.summary, !plainText(sum).isEmpty || sum.contains("<img") {
                            HTMLBlock(html: sum, color: Theme.inkSoft)
                        }
                        ForEach(s.modules) { m in moduleRow(m) }
                    } header: {
                        Text(s.name)
                    }
                    .listRowBackground(Theme.card)
                }
            } else if error == nil {
                ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            }
        }
        .scrollContentBackground(.hidden)
        .background(Theme.paper)
        .navigationTitle("Materia")
        .navigationBarTitleDisplayMode(.inline)
        .task { await load() }
        .refreshable { await load(); try? await store.syncTecTlajo() }
        .navigationDestination(item: $openTask) { AssignmentView(task: $0) }
    }

    @ViewBuilder
    private func moduleRow(_ m: Module) -> some View {
        if m.uservisible == false {
            VStack(alignment: .leading, spacing: 2) {
                Label(m.name, systemImage: "lock").foregroundStyle(Theme.inkSoft)
                if let a = m.availabilityinfo { Text(plainText(a)).font(.caption).foregroundStyle(Theme.inkSoft) }
            }
        } else {
            switch m.modname {
            case "label":
                // Texto que el maestro pone entre actividades.
                HTMLBlock(html: m.description ?? m.name)
            case "assign":
                Button {
                    openTask = tasks.first { $0.assignID == m.instance }
                        ?? TaskItem(title: m.name, due: .now, notify: false, course: course.name, link: m.url,
                                    assignID: m.instance, courseID: course.id)
                } label: {
                    moduleLabel(m.name, "doc.text", "Tarea")
                }
            case "forum":
                NavigationLink {
                    ForumView(forumID: m.instance ?? 0, name: m.name, intro: m.description)
                } label: {
                    moduleLabel(m.name, "bubble.left.and.bubble.right", "Foro")
                }
            case "resource", "folder":
                ForEach(m.files, id: \.self) { f in
                    FileRow(file: f, icon: "doc", title: m.modname == "resource" ? m.name : nil)
                }
            case "page":
                if let f = m.files.first(where: { $0.filename.hasSuffix(".html") }) {
                    FileRow(file: f, icon: "doc.richtext", title: m.name)
                } else {
                    linkRow(m, "doc.richtext")
                }
            case "url":
                // El contenido de un enlace es la dirección a la que lleva.
                if let u = m.contents?.first?.fileurl.flatMap(URL.init(string:)) {
                    Button { openURL(u) } label: { moduleLabel(m.name, "link", "Enlace") }
                } else {
                    linkRow(m, "link")
                }
            default:
                // Exámenes, cuestionarios y demás actividades se hacen en la plataforma.
                linkRow(m, m.modname == "quiz" ? "checklist" : "square.grid.2x2")
            }
        }
    }

    private func moduleLabel(_ name: String, _ icon: String, _ kind: String) -> some View {
        HStack(spacing: 12) {
            Image(systemName: icon).foregroundStyle(Theme.primary).frame(width: 24)
            VStack(alignment: .leading, spacing: 2) {
                Text(name).foregroundStyle(Theme.ink)
                Text(kind).font(.caption).foregroundStyle(Theme.inkSoft)
            }
        }
    }

    @ViewBuilder
    private func linkRow(_ m: Module, _ icon: String) -> some View {
        if let u = m.url.flatMap(URL.init(string:)) {
            Button { openURL(u) } label: { moduleLabel(m.name, icon, "Se abre en TecTlajo") }
        } else {
            moduleLabel(m.name, icon, "")
        }
    }
}

// MARK: - Calificaciones

struct GradesView: View {
    @EnvironmentObject var store: Store
    let course: TecCourse
    @State private var items: [GradeItems.Item]?
    @State private var error: String?

    var body: some View {
        List {
            if let error {
                Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(Theme.warn).listRowBackground(Theme.card)
            }
            if let items {
                if items.isEmpty {
                    Text("Todavía no hay calificaciones.").foregroundStyle(Theme.inkSoft).listRowBackground(Theme.card)
                }
                Section {
                    ForEach(items) { i in
                        let total = i.itemtype == "course"
                        HStack {
                            Text(total ? "Total del curso" : (i.itemname ?? "Actividad"))
                                .fontWeight(total ? .bold : .regular).foregroundStyle(Theme.ink)
                            Spacer()
                            Text(i.gradeformatted.map(plainText).flatMap { $0 == "-" || $0.isEmpty ? nil : $0 } ?? "—")
                                .fontWeight(.semibold).foregroundStyle(total ? Theme.primary : Theme.ink)
                        }
                    }
                }
                .listRowBackground(Theme.card)
            } else if error == nil {
                ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            }
        }
        .scrollContentBackground(.hidden)
        .background(Theme.paper)
        .navigationTitle("Calificaciones")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            guard let t = store.tecTlajo?.token,
                  let uid = UserDefaults.standard.stringArray(forKey: "tectlajoPerfil")?.dropFirst(2).first else {
                error = "Actualiza tus tareas para cargar tus calificaciones."
                return
            }
            do {
                let g: GradeItems = try await TecTlajo.call(t, "gradereport_user_get_grade_items",
                                                            [("courseid", "\(course.id)"), ("userid", uid)])
                // Primero las actividades y al final el total.
                items = (g.usergrades.first?.gradeitems ?? []).sorted { ($0.itemtype == "course" ? 1 : 0) < ($1.itemtype == "course" ? 1 : 0) }
            } catch {
                self.error = error.localizedDescription
            }
        }
    }
}

// MARK: - Foros

struct ForumView: View {
    @EnvironmentObject var store: Store
    let forumID: Int
    let name: String
    let intro: String?
    @State private var discussions: [Discussions.D]?
    @State private var canAdd = false
    @State private var writing = false
    @State private var error: String?

    private func load() async {
        guard let t = store.tecTlajo?.token else { return }
        do {
            let d: Discussions = try await TecTlajo.call(t, "mod_forum_get_forum_discussions",
                                                         [("forumid", "\(forumID)"), ("page", "0"), ("perpage", "50")])
            discussions = d.discussions
            let can: CanAdd? = try? await TecTlajo.call(t, "mod_forum_can_add_discussion", [("forumid", "\(forumID)")])
            canAdd = can?.status ?? false
            error = nil
        } catch {
            self.error = error.localizedDescription
        }
    }

    var body: some View {
        List {
            Section {
                Text(name).font(.title3.bold()).foregroundStyle(Theme.ink)
                if let intro, !plainText(intro).isEmpty {
                    Text(plainText(intro)).font(.subheadline).foregroundStyle(Theme.inkSoft).textSelection(.enabled)
                }
            }
            .listRowBackground(Theme.card)
            if let error {
                Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(Theme.warn).listRowBackground(Theme.card)
            }
            if let discussions {
                Section("Temas") {
                    if discussions.isEmpty {
                        Text("Todavía no hay temas.").foregroundStyle(Theme.inkSoft)
                    }
                    ForEach(discussions) { d in
                        NavigationLink {
                            DiscussionView(discussionID: d.discussion, name: d.name)
                        } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                HStack(spacing: 6) {
                                    if d.pinned == true { Image(systemName: "pin.fill").font(.caption).foregroundStyle(Theme.warn) }
                                    Text(d.name).fontWeight(.semibold).foregroundStyle(Theme.ink)
                                }
                                Text("\(d.userfullname ?? "") · \(when(d.created))").font(.caption).foregroundStyle(Theme.inkSoft)
                                if let n = d.numreplies, n > 0 {
                                    Label("\(n) respuesta\(n == 1 ? "" : "s")", systemImage: "bubble.left").font(.caption).foregroundStyle(Theme.inkSoft)
                                }
                            }
                            .padding(.vertical, 2)
                        }
                    }
                }
                .listRowBackground(Theme.card)
            } else if error == nil {
                ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            }
        }
        .scrollContentBackground(.hidden)
        .background(Theme.paper)
        .navigationTitle("Foro")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if canAdd { Button("Nuevo tema", systemImage: "square.and.pencil") { writing = true } }
        }
        .task { await load() }
        .refreshable { await load() }
        .sheet(isPresented: $writing) {
            PostComposer(title: "Nuevo tema", askSubject: true) { subject, text in
                guard let t = store.tecTlajo?.token else { return }
                let _: NewDiscussion = try await TecTlajo.call(t, "mod_forum_add_discussion",
                                                               [("forumid", "\(forumID)"), ("subject", subject), ("message", TecTlajo.html(text))])
                await load()
            }
        }
    }
}

struct DiscussionView: View {
    @EnvironmentObject var store: Store
    let discussionID: Int
    let name: String
    @State private var posts: [Posts.P]?
    @State private var replyTo: Posts.P?
    @State private var error: String?

    private func load() async {
        guard let t = store.tecTlajo?.token else { return }
        do {
            let p: Posts = try await TecTlajo.call(t, "mod_forum_get_discussion_posts",
                                                   [("discussionid", "\(discussionID)"), ("sortby", "created"), ("sortdirection", "ASC")])
            posts = p.posts
            error = nil
        } catch {
            self.error = error.localizedDescription
        }
    }

    var body: some View {
        List {
            if let error {
                Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(Theme.warn).listRowBackground(Theme.card)
            }
            if let posts {
                ForEach(posts) { p in
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text(p.author?.fullname ?? "").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.ink)
                            Spacer()
                            Text(when(p.timecreated)).font(.caption).foregroundStyle(Theme.inkSoft)
                        }
                        if p.parentid != nil && p.parentid != 0, let parent = posts.first(where: { $0.id == p.parentid }) {
                            Text("Respuesta a \(parent.author?.fullname ?? "")").font(.caption).foregroundStyle(Theme.inkSoft)
                        }
                        Text(plainText(p.message)).foregroundStyle(Theme.ink).textSelection(.enabled)
                        ForEach(p.attachments ?? [], id: \.url) { a in
                            FileRow(file: MFile(filename: a.filename, fileurl: a.url, filesize: nil), icon: "paperclip")
                        }
                        if p.capabilities?.reply != false {
                            Button("Responder", systemImage: "arrowshape.turn.up.left") { replyTo = p }
                                .font(.subheadline).buttonStyle(.borderless)
                        }
                    }
                    .padding(.vertical, 4)
                    .listRowBackground(Theme.card)
                }
            } else if error == nil {
                ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            }
        }
        .scrollContentBackground(.hidden)
        .background(Theme.paper)
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let first = posts?.first, first.capabilities?.reply != false {
                Button("Responder", systemImage: "arrowshape.turn.up.left") { replyTo = first }
            }
        }
        .task { await load() }
        .refreshable { await load() }
        .sheet(item: $replyTo) { p in
            PostComposer(title: "Responder a \(p.author?.fullname ?? "")", askSubject: false) { _, text in
                guard let t = store.tecTlajo?.token else { return }
                let _: NewPost = try await TecTlajo.call(t, "mod_forum_add_discussion_post",
                                                         [("postid", "\(p.id)"), ("subject", "Re: \(name)"), ("message", TecTlajo.html(text))])
                await load()
            }
        }
    }
}

/// Escribir un tema o una respuesta del foro.
struct PostComposer: View {
    @Environment(\.dismiss) private var dismiss
    let title: String
    let askSubject: Bool
    let send: (String, String) async throws -> Void
    @State private var subject = ""
    @State private var text = ""
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                if askSubject {
                    TextField("Asunto", text: $subject).listRowBackground(Theme.card)
                }
                Section {
                    TextField("Escribe tu mensaje", text: $text, axis: .vertical).lineLimit(6...)
                } footer: {
                    Text("Se publica en TecTlajo con tu nombre, igual que si lo escribieras en la página.")
                }
                .listRowBackground(Theme.card)
                if let error {
                    Text(error).foregroundStyle(Theme.danger).listRowBackground(Theme.card)
                }
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if busy { ProgressView() } else {
                        Button("Publicar") {
                            busy = true
                            Task {
                                do { try await send(subject.trimmingCharacters(in: .whitespaces), text); dismiss() }
                                catch { self.error = error.localizedDescription }
                                busy = false
                            }
                        }
                        .fontWeight(.semibold)
                        .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                  || (askSubject && subject.trimmingCharacters(in: .whitespaces).isEmpty))
                    }
                }
            }
        }
    }
}
