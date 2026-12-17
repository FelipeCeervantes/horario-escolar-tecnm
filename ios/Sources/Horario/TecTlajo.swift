import Foundation
import HorarioShared
import SwiftUI

/// TecTlajo es el Moodle de la escuela. Se usa la misma API que la app oficial de Moodle (servicio
/// moodle_mobile_app, activado por la escuela): con usuario y contraseña se pide un token una sola vez,
/// el token se guarda en el llavero y la contraseña no se guarda en ningún lado.
enum TecTlajo {
    static let site = "https://ead.tlajomulco.tecnm.mx"

    struct Token: Codable { let token: String; let user: String }

    /// Moodle responde con 200 aunque falle; el error viene en el JSON.
    static func check(_ data: Data) throws -> Data {
        if let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let msg = (json["error"] ?? json["message"]) as? String {
            if json["errorcode"] as? String == "invalidtoken" { throw TecTlajoError.expired }
            throw APIError(errorDescription: json["errorcode"] as? String == "invalidlogin" ? "Usuario o contraseña incorrectos" : msg)
        }
        return data
    }

    private static func post(_ path: String, _ form: [(String, String)]) async throws -> Data {
        var req = URLRequest(url: URL(string: site + path)!)
        req.httpMethod = "POST"
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        // Se codifica todo menos letras, números y -._~: URLComponents deja pasar & = + ; y una contraseña
        // con esos caracteres llegaba cortada o cambiada al servidor.
        let safe = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~")
        func esc(_ s: String) -> String { s.addingPercentEncoding(withAllowedCharacters: safe) ?? s }
        req.httpBody = form.map { "\(esc($0.0))=\(esc($0.1))" }.joined(separator: "&").data(using: .utf8)
        return try check(try await URLSession.shared.data(for: req).0)
    }

    static func login(user: String, password: String) async throws -> Token {
        let data = try await post("/login/token.php", [("username", user), ("password", password), ("service", "moodle_mobile_app")])
        struct R: Decodable { let token: String }
        return Token(token: try JSONDecoder().decode(R.self, from: data).token, user: user)
    }

    static func call<T: Decodable & Sendable>(_ token: String, _ function: String, _ params: [(String, String)] = []) async throws -> T {
        let data = try await post("/webservice/rest/server.php",
                                  [("wstoken", token), ("wsfunction", function), ("moodlewsrestformat", "json")] + params)
        return try JSONDecoder().decode(T.self, from: data)
    }

    /// "SCC-1014 - Lenguajes de Interfaz - Agosto a Diciembre 2026" → "Lenguajes de Interfaz".
    static func shortName(_ s: String) -> String {
        var n = s.replacingOccurrences(of: #"^[A-Z]{3}-?\d{3,4}(-[A-Z0-9]+)*\s*-?\s*"#, with: "", options: .regularExpression)
        n = n.replacingOccurrences(of: #"\s*\([^)]*\)"#, with: "", options: .regularExpression)
        if let r = n.range(of: " - ") { n = String(n[..<r.lowerBound]) }
        return n.trimmingCharacters(in: .whitespaces).isEmpty ? s : n.trimmingCharacters(in: .whitespaces)
    }

    /// Mismo UUID siempre para la misma tarea de Moodle, así no se duplica al sincronizar.
    static func taskID(_ assignID: Int) -> UUID {
        UUID(uuidString: String(format: "7ec71a10-0000-4000-8000-%012x", assignID))!
    }
}

enum TecTlajoError: LocalizedError {
    case expired
    var errorDescription: String? { "Tu sesión de TecTlajo venció. Vuelve a conectarla." }
}

// MARK: - Lo que regresa Moodle

private struct SiteInfo: Decodable { let userid: Int; let fullname: String; let username: String }
private struct TimelineCourses: Decodable {
    let courses: [C]
    struct C: Decodable { let id: Int; let fullname: String; let coursecategory: String?; let startdate: Int?; let enddate: Int? }
}

/// Un curso de TecTlajo. `current` = en curso según sus fechas en Moodle.
struct TecCourse: Codable, Identifiable, Hashable, Sendable {
    let id: Int
    let name: String
    let fullname: String
    let category: String
    let current: Bool
}
private struct Assignments: Decodable {
    let courses: [C]
    struct C: Decodable { let id: Int; let fullname: String; let assignments: [A] }
    struct A: Decodable { let id: Int; let cmid: Int; let name: String; let duedate: Int }
}
private struct ActionEvents: Decodable {
    let events: [E]
    struct E: Decodable { let instance: Int?; let modulename: String? }
}

// MARK: - Sincronizar

extension Store {
    var tecTlajo: TecTlajo.Token? {
        get {
            // Se lee del llavero una vez y se recuerda (solo si existe: sin conectar no hay nada que recordar).
            if let t = tecTokenCache { return t }
            tecTokenCache = Keychain.load(account: "tectlajo").flatMap { try? JSONDecoder().decode(TecTlajo.Token.self, from: $0) }
            return tecTokenCache
        }
        set {
            tecTokenCache = newValue
            Keychain.save(newValue.flatMap { try? JSONEncoder().encode($0) }, account: "tectlajo")
            objectWillChange.send()
        }
    }

    /// Todos los cursos del alumno en TecTlajo (la plataforma también muestra los de semestres pasados).
    var tecCourses: [TecCourse] {
        get {
            if let c = tecCoursesCache { return c }
            let c = UserDefaults.standard.data(forKey: "tectlajoCursos").flatMap { try? JSONDecoder().decode([TecCourse].self, from: $0) } ?? []
            tecCoursesCache = c
            return c
        }
        set {
            tecCoursesCache = newValue
            UserDefaults.standard.set(try? JSONEncoder().encode(newValue), forKey: "tectlajoCursos"); objectWillChange.send()
        }
    }

    /// Cursos que el alumno movió a mano: ocultos de "Mis materias" o agregados aunque Moodle no los marque en curso.
    private var tecHidden: Set<Int> {
        get { Set(UserDefaults.standard.array(forKey: "tectlajoOcultos") as? [Int] ?? []) }
        set { UserDefaults.standard.set(Array(newValue), forKey: "tectlajoOcultos") }
    }
    private var tecShown: Set<Int> {
        get { Set(UserDefaults.standard.array(forKey: "tectlajoMostrados") as? [Int] ?? []) }
        set { UserDefaults.standard.set(Array(newValue), forKey: "tectlajoMostrados") }
    }

    /// "Mis materias": las que están en curso, más las que el alumno agregó, menos las que ocultó.
    var myCourses: [TecCourse] {
        tecCourses.filter { ($0.current || tecShown.contains($0.id)) && !tecHidden.contains($0.id) }
    }

    func setInMyCourses(_ c: TecCourse, _ on: Bool) {
        if on { tecHidden.remove(c.id); if !c.current { tecShown.insert(c.id) } }
        else { tecShown.remove(c.id); tecHidden.insert(c.id) }
        objectWillChange.send()
        Task { try? await syncTecTlajo() }
    }

    /// Tareas de TecTlajo que ya se notificaron, para no repetir.
    private var tecSeen: Set<Int>? {
        get { (UserDefaults.standard.array(forKey: "tectlajoVistas") as? [Int]).map(Set.init) }
        set { UserDefaults.standard.set(newValue.map(Array.init), forKey: "tectlajoVistas") }
    }

    func connectTecTlajo(user: String, password: String) async throws {
        tecTlajo = try await TecTlajo.login(user: user, password: password)
        tecSeen = nil   // la primera vez no se notifica todo lo que ya existía
        // Ya quedó conectada: si falla bajar las tareas, el error sale arriba de la lista, no aquí.
        try? await syncTecTlajo()
    }

    func disconnectTecTlajo() {
        tecTlajo = nil
        tecSeen = nil
        tecCourses = []
        tasks.removeAll { $0.link != nil }
    }

    /// Baja las tareas de los cursos del alumno. Las que no están entregadas salen pendientes;
    /// las nuevas desde la última vez se avisan con una notificación.
    func syncTecTlajo() async throws {
        guard let t = tecTlajo?.token else { return }
        do {
            let me: SiteInfo = try await TecTlajo.call(t, "core_webservice_get_site_info")
            // Para llenar portadas: nombre completo y usuario (en la escuela es el número de control); el id, para calificaciones.
            UserDefaults.standard.set([me.fullname, me.username, "\(me.userid)"], forKey: "tectlajoPerfil")
            let list: TimelineCourses = try await TecTlajo.call(t, "core_course_get_enrolled_courses_by_timeline_classification",
                                                                [("classification", "all"), ("limit", "0"), ("offset", "0"), ("sort", "fullname")])
            let now = Int(Date.now.timeIntervalSince1970)
            tecCourses = list.courses.map { c in
                // "En curso" como lo calcula Moodle: ya empezó y no ha terminado (sin fecha de fin cuenta como en curso).
                TecCourse(id: c.id, name: TecTlajo.shortName(c.fullname), fullname: c.fullname, category: c.coursecategory ?? "",
                          current: (c.startdate ?? 0) <= now && ((c.enddate ?? 0) == 0 || (c.enddate ?? 0) > now))
            }
            guard !list.courses.isEmpty else { return }
            // Se piden las tareas de todos los cursos para no avisar de golpe al volver a mostrar uno oculto,
            // pero solo las de "Mis materias" salen en la lista.
            let a: Assignments = try await TecTlajo.call(t, "mod_assign_get_assignments",
                                                         list.courses.enumerated().map { ("courseids[\($0.offset)]", "\($0.element.id)") })
            let mine = Set(myCourses.map(\.id))
            // Moodle solo pone "acción pendiente" a lo que falta entregar.
            let from = Int(Date.now.timeIntervalSince1970) - 60 * 86400
            let ev: ActionEvents = try await TecTlajo.call(t, "core_calendar_get_action_events_by_timesort",
                                                           [("timesortfrom", "\(from)"), ("limitnum", "50")])
            let pending = Set(ev.events.filter { $0.modulename == "assign" }.compactMap(\.instance))

            let recent = Date.now - 30 * 86400
            var fresh: [TaskItem] = []
            for c in a.courses where mine.contains(c.id) {
                for x in c.assignments where x.duedate > 0 {
                    let due = Date(timeIntervalSince1970: TimeInterval(x.duedate))
                    let open = pending.contains(x.id)
                    if !open && due < recent { continue }   // lo viejo y entregado no estorba
                    let id = TecTlajo.taskID(x.id)
                    let kept = tasks.first { $0.id == id }
                    fresh.append(TaskItem(id: id, title: x.name, due: due,
                                          done: !open || kept?.done == true, notify: kept?.notify ?? true,
                                          course: TecTlajo.shortName(c.fullname),
                                          link: "\(TecTlajo.site)/mod/assign/view.php?id=\(x.cmid)",
                                          assignID: x.id, courseID: c.id))
                }
            }

            let ids = Set(a.courses.flatMap { $0.assignments.map(\.id) })
            if let seen = tecSeen {
                for c in a.courses where mine.contains(c.id) {
                    for x in c.assignments where !seen.contains(x.id) {
                        let due = x.duedate > 0
                            ? " · entrega " + Date(timeIntervalSince1970: TimeInterval(x.duedate)).formatted(.dateTime.weekday(.wide).day().hour().minute())
                            : ""
                        notifyNow(id: "tt-\(x.id)", title: "Nueva tarea · \(TecTlajo.shortName(c.fullname))", body: x.name + due)
                    }
                }
            }
            tecSeen = ids.union(tecSeen ?? [])
            tasks = tasks.filter { $0.link == nil } + fresh
            tecError = nil
        } catch TecTlajoError.expired {
            disconnectTecTlajo()
            tecError = TecTlajoError.expired.errorDescription
        } catch {
            tecError = error.localizedDescription
            throw error
        }
    }
}

// MARK: - Pantalla para conectar

struct TecTlajoConnect: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    @State private var user = ""
    @State private var password = ""
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Usuario", text: $user)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .textContentType(.username)
                    SecureField("Contraseña", text: $password)
                        .textContentType(.password)
                } footer: {
                    Text("Son los mismos datos con los que entras a TecTlajo. La contraseña solo se usa para conectar y no se guarda; tus tareas se quedan en tu teléfono.")
                }
                .listRowBackground(Theme.card)
                if let error {
                    Text(error).foregroundStyle(Theme.danger).listRowBackground(Theme.card)
                }
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .navigationTitle("Conectar TecTlajo")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if busy { ProgressView() } else {
                        Button("Conectar") {
                            busy = true
                            error = nil
                            Task {
                                do {
                                    try await store.connectTecTlajo(user: user.trimmingCharacters(in: .whitespaces), password: password)
                                    dismiss()
                                } catch {
                                    self.error = error.localizedDescription
                                }
                                busy = false
                            }
                        }
                        .fontWeight(.semibold)
                        .disabled(user.trimmingCharacters(in: .whitespaces).isEmpty || password.isEmpty)
                    }
                }
            }
        }
    }
}
