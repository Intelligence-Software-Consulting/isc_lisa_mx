// swift-tools-version:5.9
// LisaCore: lógica de dominio de LISA Mx sin dependencias de UI ni de cámara.
// Se compila en iOS, macOS y Linux para poder probarla con `swift test`.
import PackageDescription

let package = Package(
    name: "LisaCore",
    defaultLocalization: "es",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "LisaCore", targets: ["LisaCore"])
    ],
    targets: [
        .target(
            name: "LisaCore",
            // El motor nativo tarda ~80 ms por ventana sin optimizar y ~7 ms optimizado;
            // se compila optimizado también en Debug para que la app sea usable al depurar.
            swiftSettings: [.unsafeFlags(["-O"], .when(configuration: .debug))]
        ),
        .testTarget(name: "LisaCoreTests", dependencies: ["LisaCore"])
    ]
)
