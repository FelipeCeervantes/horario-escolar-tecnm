// swift-tools-version: 6.0

import PackageDescription

let package = Package(
    name: "Horario",
    platforms: [
        .iOS(.v17),
        .macOS(.v14),
    ],
    products: [
        .library(name: "Horario", targets: ["Horario"]),
        .library(name: "HorarioWidget", targets: ["HorarioWidget"]),
    ],
    targets: [
        // Modelos y guardado compartidos entre la app y los widgets.
        .target(name: "HorarioShared"),
        .target(name: "Horario", dependencies: ["HorarioShared"]),
        // ponytail: `-u _main` evita que el enlazador borre el widget al ser una extensión (ver xtool PR #320);
        // quitar cuando xtool lo arregle.
        .target(name: "HorarioWidget",
                linkerSettings: [.unsafeFlags(["-Xlinker", "-u", "-Xlinker", "_main"])]),
    ]
)
