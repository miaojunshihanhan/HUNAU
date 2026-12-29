import Foundation
import Testing
@testable import HUNAU

@MainActor struct LibraryTests {
    @Test func floorsAndFixtures() {
        #expect(preferredFloor(["10F","一楼","二层"]) == "二层")
        #expect(preferredFloor(["10F","三楼"]) == "三楼")
        #expect(LibrarySlot(day:"",start:"08:30",end:"10:00").durationLabel == "1 小时 30 分钟")
        let config:[CampusJSON] = [["name":"窗","x":1,"y":1],["type":"door","x":2,"y":3]]
        let raw:CampusJSON = ["otherDatas":["x":3,"y":3,"config":config] as CampusJSON,
                              "seatDatas":[["x":2,"y":2,"seatNum":"1"] as CampusJSON]]
        let frame = LibraryFrame(grid:LibraryGrid(raw,used:[]),camera:LibraryCamera(yaw:0,pitch:1),
            size:CGSize(width:300,height:300),corridor:false,flat:false,level:0)
        #expect(frame.groups()[5].count == 1)
        #expect(frame.groups()[6].first?.y == 1)
    }
    @Test func mapAndTime() {
        let raw:CampusJSON = ["otherDatas":["x":2,"y":2,"config":"[{\"label\":\"窗\",\"x\":1,\"y\":2}]"] as CampusJSON,
                              "seatDatas":[["x":1,"y":1,"seatNum":"001"] as CampusJSON]]
        let grid = LibraryGrid(raw,used:["1"])
        #expect(grid.valid)
        #expect(grid.seats.first?.available == false)
        #expect(grid.cells.last?.label == "窗")
        #expect(!LibraryGrid([:],used:[]).valid)
        #expect(LibraryAPI.clock("-3600000") == "07:00")
        #expect(LibraryAPI.clock("50400000") == "22:00")
    }
    @Test func rotationAndSchedule() {
        let rows:[CampusJSON] = [["x":1,"y":1,"seatNum":"001"],["x":3,"y":2,"seatNum":"002"]]
        let grid = LibraryGrid(["otherDatas":["x":3,"y":2] as CampusJSON,"seatDatas":rows],used:[])
        #expect(grid.valid)
        for angle in [CGFloat.zero,0.7,1.6,3.2,5.1] {
            let frame = LibraryFrame(grid:grid,camera:LibraryCamera(yaw:angle,pitch:0.94),
                size:CGSize(width:320,height:240),corridor:false,flat:false,level:0)
            for seat in grid.seats { #expect(frame.hit(frame.seat(seat))?.number == seat.number) }
        }
        let hours = LibraryHours(day:"",times:["11:00","12:00","13:00","13:30","14:00","17:00"],
            advance:1,minimum:1,maximum:3,pauses:[("12:00","13:00")])
        #expect(hours.ends("11:00") == ["12:00"])
        #expect(hours.ends("13:00") == ["14:00"])
    }
    @Test func bookFields() throws {
        let result = try LibraryAPI.catalog("共 27 条<div class=list><ul><li><div class=title>测试</div><div class=detail><p>信息：1 测试 匿名编著 A1/2 7-88004-367-5</p></div></li></ul></div>")
        #expect(result.1 == 27)
        #expect(result.0.first?.info.contains("索书号：A1/2") == true)
    }
}
