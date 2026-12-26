import StoreKit
import ComposeApp

/// Donations through StoreKit 2, see `StoreKitBridge` in the shared code. They are consumables that
/// unlock nothing, so finishing the transaction is all there is to do.
final class DonationStoreKit: NSObject, StoreKitBridge {
    @MainActor private var products: [String: Product] = [:]
    private var transactions: Task<Void, Never>?

    override init() {
        super.init()
        // one left from an earlier launch, then those approved later, e.g. by a parent
        transactions = Task.detached {
            for await result in Transaction.unfinished {
                await Self.finish(result)
            }
            for await result in Transaction.updates {
                await Self.finish(result)
            }
        }
    }

    func loadPrices(productIds: [String], callback: PricesCallback) {
        Task { @MainActor in
            let loaded = (try? await Product.products(for: productIds)) ?? []
            var prices: [String: String] = [:]
            for product in loaded {
                products[product.id] = product
                prices[product.id] = product.displayPrice
            }
            callback.onPrices(prices: prices)
        }
    }

    func purchase(productId: String, callback: PurchaseCallback) {
        Task { @MainActor in
            guard let product = products[productId] else {
                callback.onResult(result: .failed)
                return
            }
            do {
                switch try await product.purchase() {
                case .success(let verification):
                    let verified = await Self.finish(verification)
                    callback.onResult(result: verified ? .completed : .failed)
                case .pending:
                    callback.onResult(result: .pending)
                case .userCancelled:
                    callback.onResult(result: .cancelled)
                @unknown default:
                    callback.onResult(result: .failed)
                }
            } catch {
                callback.onResult(result: .failed)
            }
        }
    }

    @discardableResult
    private static func finish(_ result: VerificationResult<Transaction>) async -> Bool {
        guard case .verified(let transaction) = result else { return false }
        await transaction.finish()
        return true
    }
}
