import SwiftUI

@main
struct FordisApp: App {
    @StateObject private var mesh = MeshController()

    var body: some Scene {
        WindowGroup {
            RootView().environmentObject(mesh)
        }
    }
}
