import SwiftUI

@main
struct FordosApp: App {
    @StateObject private var mesh = MeshController()

    var body: some Scene {
        WindowGroup {
            RootView().environmentObject(mesh)
        }
    }
}
