import SwiftUI
import WidgetKit

@main struct HorarioWidgets: WidgetBundle {
    var body: some Widget {
        AccesosWidget()
    }
}

// Accesos rápidos: abren la app en una pantalla concreta (horarioescolar://...).
// ponytail: sin datos propios; con Apple ID gratuito el widget no puede leer lo que guarda la app.

struct AccesosEntry: TimelineEntry {
    var date = Date()
}

struct AccesosProvider: TimelineProvider {
    func placeholder(in context: Context) -> AccesosEntry { AccesosEntry() }
    func getSnapshot(in context: Context, completion: @escaping (AccesosEntry) -> Void) { completion(AccesosEntry()) }
    func getTimeline(in context: Context, completion: @escaping (Timeline<AccesosEntry>) -> Void) {
        completion(Timeline(entries: [AccesosEntry()], policy: .never))
    }
}

struct AccesosWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "Accesos", provider: AccesosProvider()) { _ in
            AccesosView()
        }
        .configurationDisplayName("Accesos rápidos")
        .description("Nueva tarea, horario y tareas con un toque.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

struct AccesosView: View {
    @Environment(\.widgetFamily) private var family

    var body: some View {
        Group {
            if family == .systemSmall {
                VStack(spacing: 6) {
                    Image(systemName: "plus.circle.fill").font(.system(size: 40))
                    Text("Nueva tarea").font(.caption.bold())
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .widgetURL(URL(string: "horarioescolar://nueva-tarea"))
            } else {
                HStack(spacing: 10) {
                    tile("plus.circle.fill", "Nueva tarea", "horarioescolar://nueva-tarea")
                    tile("calendar", "Horario", "horarioescolar://horario")
                    tile("checklist", "Tareas", "horarioescolar://tareas")
                }
            }
        }
        .containerBackground(.fill.tertiary, for: .widget)
    }

    private func tile(_ icon: String, _ title: String, _ url: String) -> some View {
        Link(destination: URL(string: url)!) {
            VStack(spacing: 6) {
                Image(systemName: icon).font(.title)
                Text(title).font(.caption.bold())
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(.fill.quaternary, in: RoundedRectangle(cornerRadius: 14))
        }
    }
}
