import Metal
import Testing
@testable import HUNAU

@MainActor struct LiquidGlassShaderTests {
    @Test func buildsGlassPipeline() throws {
        guard MTLCreateSystemDefaultDevice() != nil else { return }
        let renderer = try #require(LiquidGlassRenderer.shared)
        #expect(renderer.pipelineState.device.registryID == renderer.device.registryID)
    }
}
