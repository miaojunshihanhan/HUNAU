import Foundation
import Testing
@testable import HUNAU

@MainActor struct SurveyBusTests {
    @Test func questions() throws {
        var q = try SurveyField(["dm":"x","stType":"2","btInd":"1","jg":"a，b",
                                 "stxxList":[["dm":"a","mc":"甲"],["dm":"b","mc":"乙"]]])
        #expect(q.multi && q.valid && q.answers == ["a","b"])
        q.answers = []
        #expect(!q.valid)
        let date = try SurveyField(["dm":"d","stType":"4","txType":"3","jg":"2025-02-29"])
        #expect(!date.valid)
        let phone = try SurveyField(["dm":"p","stType":"4","txType":"2","jg":"abc"])
        #expect(!phone.valid)
    }

    @Test func liveFleet() throws {
        let sample = #"{"data":{"gps_data":[{"bus_id":1,"lat":28.181948,"lng":113.084995,"age":1,"status":1,"direct":180,"speed":10},{"bus_id":2,"age":31,"lat":28.181948,"lng":113.084995,"status":1}]}}"#
        let fleet = try Shuttle.decode(Data(sample.utf8),old: [])
        #expect(fleet.count == 1)
        #expect(fleet.first?.direction == 1)
        #expect(fleet.first?.eta(10) == 1)
        #expect(throws: (any Error).self) { try Shuttle.decode(Data(),old: fleet) }
    }
}
