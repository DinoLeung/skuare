import UIKit
import SwiftUI
import ComposeApp

// created once: it finishes unfinished transactions for as long as the app runs
private let donationStoreKit = DonationStoreKit()

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController(storeKit: donationStoreKit)
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

struct ContentView: View {
    var body: some View {
        ComposeView()
                .ignoresSafeArea(.keyboard) // Compose has own keyboard handler
    }
}



