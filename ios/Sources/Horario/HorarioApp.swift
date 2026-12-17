import SwiftUI

@main
struct HorarioApp: App {
    @StateObject private var store = Store.shared
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(store)
                .tint(brand)
                .fontDesign(.rounded)   // letra redondeada: más amable y fácil de leer
                .onOpenURL { store.open($0) }
                // Sin push en iOS (Apple ID gratuito): los avisos se bajan cada vez que se abre la app.
                .onChange(of: phase, initial: true) {
                    if phase == .active { Task { await store.sync(); try? await store.syncTecTlajo() } }
                    if phase == .background { store.scheduleBackgroundCheck() }
                }
                // Con la app abierta revisa cada minuto si llegó el maestro o hay avisos nuevos.
                .task(id: phase) {
                    while phase == .active && !Task.isCancelled {
                        try? await Task.sleep(for: .seconds(60))
                        await store.refreshToday()
                    }
                }
        }
        // Con la app cerrada iOS la despierta de vez en cuando para revisar avisos y tareas nuevas.
        .backgroundTask(.appRefresh(Store.refreshID)) { await Store.backgroundRefresh() }
    }
}
