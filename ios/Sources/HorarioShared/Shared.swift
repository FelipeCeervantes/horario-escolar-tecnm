import Foundation
import SwiftUI
#if canImport(UIKit)
import UIKit

/// Un color que cambia solo entre modo claro y oscuro.
public func dyn(_ light: UInt32, _ dark: UInt32) -> Color {
    Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(hex: dark) : UIColor(hex: light) })
}

extension UIColor {
    public convenience init(hex: UInt32) {
        self.init(red: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255,
                  blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
    }
}
#else
public func dyn(_ light: UInt32, _ dark: UInt32) -> Color {
    Color(red: Double((light >> 16) & 0xFF) / 255, green: Double((light >> 8) & 0xFF) / 255, blue: Double(light & 0xFF) / 255)
}
#endif

/// "Papel y pizarrón": fondos suaves (nada de blanco o negro puro) para que no canse la vista.
/// Todos los textos cumplen contraste 4.5:1 en ambos modos.
public enum Theme {
    public static let paper = dyn(0xF3F6F4, 0x141B18)       // fondo: papel / pizarrón
    public static let card = dyn(0xFFFFFF, 0x1E2723)
    public static let raised = dyn(0xE7EDEA, 0x28332E)      // chips y controles
    public static let ink = dyn(0x1D2925, 0xE2E9E5)
    public static let inkSoft = dyn(0x56665F, 0x9FB0A8)
    public static let line = dyn(0xDCE3DF, 0x33403A)
    public static let primary = dyn(0x2D6A5A, 0x7FC6B0)     // verde pizarrón
    public static let onPrimary = dyn(0xFFFFFF, 0x0F1F1A)
    public static let pencil = dyn(0xE2B13C, 0xE8BE57)      // amarillo lápiz: solo para "ahora"
    public static let onPencil = Color(red: 0.17, green: 0.13, blue: 0.0)
    public static let danger = dyn(0xB9483A, 0xE58C7C)
    public static let warn = dyn(0xA86A12, 0xE0AA55)
}

/// Colores de materia: misma intensidad media, ninguno chillón.
public let palette: [Color] = [
    dyn(0x4A78B0, 0x86A9D6), // azul
    dyn(0x3F8A64, 0x7DC09B), // verde
    dyn(0xB97A22, 0xDDA85A), // ámbar
    dyn(0xB4546F, 0xDD8FA6), // rosa
    dyn(0x7A5DB0, 0xAE97DA), // lila
    dyn(0x2F8A95, 0x74C0C9), // turquesa
    dyn(0xB0573F, 0xDD9079), // ladrillo
    dyn(0x5560AE, 0x939CDA), // índigo
]
public func subjectColor(_ i: Int) -> Color { palette[((i % palette.count) + palette.count) % palette.count] }

/// "8:05" (24 h, como se usa en la escuela).
public func clockText(_ d: Date) -> String {
    let m = minutes(d)
    return String(format: "%d:%02d", m / 60, m % 60)
}

public func minutes(_ d: Date) -> Int {
    Calendar.current.component(.hour, from: d) * 60 + Calendar.current.component(.minute, from: d)
}

/// Un bloque de clase: un día de la semana con hora de inicio y fin.
public struct Slot: Identifiable, Codable, Hashable, Sendable {
    public var id: UUID
    public var weekday: Int          // 1 = domingo ... 7 = sábado (como Calendar)
    public var start: Date
    public var end: Date
    public var room: String?         // aula de este bloque (clases de la escuela)

    public init(id: UUID = UUID(), weekday: Int, start: Date, end: Date, room: String? = nil) {
        self.id = id; self.weekday = weekday; self.start = start; self.end = end; self.room = room
    }
}

/// Una materia puede tener varios bloques (distintos días y horas).
public struct Subject: Identifiable, Codable, Hashable, Sendable {
    public var id: UUID
    public var name: String
    public var room: String
    public var color: Int            // índice en `palette`
    public var slots: [Slot]
    public var bring: String?        // qué llevar (opcional para poder leer datos guardados antes)
    public var teacher: String?      // clases de la escuela
    public var group: String?

    public init(id: UUID = UUID(), name: String = "", room: String = "", color: Int = 0,
                slots: [Slot] = [], bring: String? = nil, teacher: String? = nil, group: String? = nil) {
        self.id = id; self.name = name; self.room = room; self.color = color
        self.slots = slots; self.bring = bring; self.teacher = teacher; self.group = group
    }
}

public struct TaskItem: Identifiable, Codable, Hashable, Sendable {
    public var id: UUID
    public var title: String
    public var due: Date
    public var done: Bool
    public var notify: Bool
    public var subjectID: UUID?
    public var school: Bool?         // true = la dejó el maestro (viene de Supabase)
    public var course: String?       // tareas de TecTlajo: nombre del curso
    public var link: String?         // tareas de TecTlajo: dónde abrirla en la plataforma
    public var assignID: Int?        // tareas de TecTlajo: id de la tarea y del curso en Moodle
    public var courseID: Int?

    public init(id: UUID = UUID(), title: String = "", due: Date = Date.now.addingTimeInterval(3600),
                done: Bool = false, notify: Bool = true, subjectID: UUID? = nil, school: Bool? = nil,
                course: String? = nil, link: String? = nil, assignID: Int? = nil, courseID: Int? = nil) {
        self.id = id; self.title = title; self.due = due; self.done = done
        self.notify = notify; self.subjectID = subjectID; self.school = school
        self.course = course; self.link = link; self.assignID = assignID; self.courseID = courseID
    }
}

public struct Saved: Codable, Sendable {
    public var subjects: [Subject]
    public var tasks: [TaskItem]
    public var classes: [Subject]?   // copia de las clases de la escuela para ver el horario sin internet

    public init(subjects: [Subject], tasks: [TaskItem], classes: [Subject]) {
        self.subjects = subjects; self.tasks = tasks; self.classes = classes
    }
}

/// Guarda los datos en un archivo de la app.
/// ponytail: los widgets no pueden leerlo; con Apple ID gratuito no hay App Groups ni llavero compartido
/// (xtool firma cada binario con su propio grupo). Con cuenta de pago se pondría en un App Group.
public enum SharedData {
    private static let file = URL.documentsDirectory.appending(path: "datos.json")

    public static func load() -> Saved? {
        guard let data = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder().decode(Saved.self, from: data)
    }

    public static func save(_ saved: Saved) {
        if let data = try? JSONEncoder().encode(saved) { try? data.write(to: file, options: .atomic) }
    }
}
