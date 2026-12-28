import Testing
@testable import LiveLab

struct SessionCredentialsTests {
    @Test func trimsPastedCredentials() throws {
        let credentials = try SessionCredentials(serverURL: " wss://example.livekit.cloud\n", token: " test-token\n")
        #expect(credentials.serverURL.absoluteString == "wss://example.livekit.cloud")
        #expect(credentials.token == "test-token")
    }

    @Test(arguments: [
        "ws://example.livekit.cloud",
        "wss://",
        "wss://name:password@example.livekit.cloud",
        "wss://example.livekit.cloud?token=test",
    ])
    func rejectsInvalidServerURL(_ url: String) {
        #expect(throws: SessionFailure.invalidServerURL) {
            try SessionCredentials(serverURL: url, token: "test-token")
        }
    }

    @Test func rejectsEmptyToken() {
        #expect(throws: SessionFailure.missingToken) {
            try SessionCredentials(serverURL: "wss://example.livekit.cloud", token: " \n")
        }
    }
}
