import Foundation
import Testing
@testable import HUNAU

@MainActor struct LibraryTests {
    @Test func validatesMatchAndMergesHistory() {
        let seat = LibraryCell(x: 1, y: 1, number: "01", label: "")
        func matches(_ cells: [LibraryCell]) -> Bool {
            cells.availableMatch("01")
        }
        #expect(matches([seat]))
        #expect(!matches([]))
        #expect(!matches([seat, seat]))
        #expect(!matches([LibraryCell(x: 1, y: 1, number: "01", label: "已占用")]))
        let row = LibraryItem(["id": "a"])
        #expect([row, row, LibraryItem(), LibraryItem()].uniqueBookings().count == 3)
    }

    @Test func libraryInlineStepsAndScene() {
        let quick = LibraryPage(tab:.quick,stage:.result,history:false)
        #expect(quick == .match)
        #expect(quick.showsRoom && quick.isResult)
        let time = LibraryPage(tab:.manual,stage:.time,history:false)
        #expect(time == .time)
        #expect(time.showsRoom && !time.isResult)
        #expect(LibraryPage(tab:.manual,stage:.result,history:false) == .seats)
        for tab in LibraryTab.allCases {
            let home = LibraryPage(tab:tab,stage:.home,history:false)
            let history = LibraryPage(tab:tab,stage:.home,history:true)
            #expect(home == .home && !home.showsRoom)
            #expect(history == .history && !history.showsRoom)
        }
    }
    @Test func orbitAroundEdgeSeat() {
        let rows:[CampusJSON] = [["x":1,"y":1,"seatNum":"A"],["x":64,"y":1,"seatNum":"B"],
                                 ["x":64,"y":40,"seatNum":"C"],["x":1,"y":40,"seatNum":"D"]]
        let grid = LibraryGrid(["otherDatas":["x":64,"y":40] as CampusJSON,"seatDatas":rows],used:[])
        for corridor in [false,true] {
            let base = LibraryFrame(grid:grid,camera:LibraryCamera(yaw:-0.22,pitch:0.94),
                size:CGSize(width:360,height:240),corridor:corridor,flat:false,level:0)
            for seat in grid.seats {
                var cam = base.focused(seat,zoom:70/base.unit)
                for i in 0...24 {
                    cam.yaw = CGFloat(i)*CGFloat.pi/12
                    cam.pitch = [CGFloat(0.48),0.94,1.54][i%3]
                    let size = CGSize(width:360,height:i%2 == 0 ? 240 : 720)
                    let f = LibraryFrame(grid:grid,camera:cam,size:size,corridor:corridor,flat:false,level:0)
                    let p = f.seat(seat)
                    #expect(abs(p.x-size.width/2) < 0.01)
                    #expect(abs(p.y-size.height/2) < 0.01)
                    #expect(f.hit(p)?.number == seat.number)
                    #expect(!f.groups()[3].isEmpty)
                }
            }
        }
    }
    @Test func boundaryAndWindows() {
        var cells = [LibraryCell(x:4,y:4,number:"01",label:"")]
        for x in 1...9 {
            for y in 1...9 where x == 1 || x == 9 || y == 1 || y == 9 {
                if x == 1 && (y == 3 || y == 6) { continue }
                cells.append(LibraryCell(x:x,y:y,number:"",label:"设施"))
            }
        }
        let result = LibraryGrid.boundary(cells,9,9)
        let windows = result.filter { $0.label == "窗" }
        #expect(windows.count == 5)
        #expect(windows.allSatisfy { $0.x == 9 && abs(sin($0.wall?.turn ?? 0)) > 0.5 })
        #expect(result.filter { $0.label == "门" }.count == 2)
        #expect(result.contains { $0.number == "01" })
        let sparse = cells.filter { $0.x != 9 }
        #expect(!LibraryGrid.boundary(sparse,9,9).contains { $0.label == "窗" })
    }
    @Test func insetFacilitiesUseWallsDoorsAndWindows() {
        var config = [CampusJSON]()
        for x in 4...12 {
            if !(7...8).contains(x) { config.append(["x":x,"y":3,"type":1]) }
            config.append(["x":x,"y":11,"type":1])
        }
        for y in 4...10 {
            config.append(["x":3,"y":y,"type":1])
            config.append(["x":13,"y":y,"type":1])
        }
        config.append(["x":5,"y":3,"type":1])
        config.append(["x":7,"y":6,"type":1])
        let raw:CampusJSON = ["otherDatas":["x":17,"y":14,"config":config] as CampusJSON,
                              "seatDatas":[["x":7,"y":6,"seatNum":"01"] as CampusJSON]]
        let grid = LibraryGrid(raw,used:[])
        #expect(grid.valid)
        let frame = LibraryFrame(grid:grid,camera:LibraryCamera(yaw:0,pitch:1),
            size:CGSize(width:800,height:800),corridor:false,flat:true,level:0)
        for simple in [false,true] {
            let groups = frame.groups(simple:simple)
            #expect(groups[4].count == 33)
            #expect(groups[5].count == 5)
            #expect(groups[6].count == 1)
            #expect(groups[10].isEmpty)
        }
    }
    @Test func recessedWallWithDoorGaps() {
        for gap in [1,2,3,4,5,10] {
            var cells = [LibraryCell(x:14,y:9,number:"01",label:"")]
            func wall(_ x:Int,_ y:Int) { cells.append(LibraryCell(x:x,y:y,number:"",label:"设施")) }
            for x in 1...31 {
                if !(6...21).contains(x) { wall(x,1) }
                if (5...22).contains(x) && !(8..<(8+gap)).contains(x) { wall(x,3) }
                wall(x,16)
            }
            wall(5,2); wall(22,2)
            for y in 2...15 { wall(1,y); wall(31,y) }
            let result = LibraryGrid.boundary(cells,31,16)
            #expect(!result.contains { $0.label == "设施" || ($0.y == 1 && (6...21).contains($0.x)) })
            let doors = result.filter { $0.label.contains("门") }
            #expect(doors.allSatisfy { $0.y == 3 })
            #expect(doors.filter { $0.label == "双开门" && $0.wall?.width == 2 }.count == gap/2)
            #expect(doors.filter { $0.label == "门" && $0.wall?.width == 1 }.count == gap%2)
            let windows = result.filter { $0.y == 16 && $0.label == "窗" }.map(\.x).sorted()
            #expect(zip(windows,windows.dropFirst()).contains { pair in pair.1-pair.0 == 3 })
        }
    }
    @Test func recessedCornerIsNotADoor() {
        var cells = [LibraryCell(x:7,y:9,number:"01",label:"")]
        func wall(_ x:Int,_ y:Int) { cells.append(LibraryCell(x:x,y:y,number:"",label:"设施")) }
        for x in 1...13 {
            wall(x,(6...8).contains(x) ? 5 : 1)
            wall(x,12)
        }
        for y in 2...5 { wall(5,y); wall(9,y) }
        for y in 2...11 { wall(1,y); wall(13,y) }
        let result = LibraryGrid.boundary(cells,13,12)
        #expect(result.filter { $0.number.isEmpty }.allSatisfy { $0.label == "墙" })
        #expect(result.filter { $0.x == 5 && $0.y == 5 }.count == 2)
        #expect(result.filter { $0.x == 9 && $0.y == 5 }.count == 2)
    }
    @Test func diagonalWallVisibility() {
        var config = [CampusJSON]()
        for i in 0..<8 {
            if i != 3 { config.append(["x":1+i,"y":9-i,"type":1]) }
            config.append(["x":9+i,"y":1+i,"type":1])
            config.append(["x":17-i,"y":9+i,"type":1])
            config.append(["x":9-i,"y":17-i,"type":1])
        }
        let raw:CampusJSON = ["otherDatas":["x":17,"y":17,"config":config] as CampusJSON,
                              "seatDatas":[["x":9,"y":9,"seatNum":"01"] as CampusJSON]]
        let grid = LibraryGrid(raw,used:[])
        #expect(grid.cells.filter { $0.label == "窗" }.count == 5)
        #expect(grid.cells.filter { $0.label == "门" }.count == 1)
        for yaw in [CGFloat.zero,0.6,0.9,1.9,3.14,4.8] {
            let frame = LibraryFrame(grid:grid,camera:LibraryCamera(yaw:yaw,pitch:1),
                size:CGSize(width:800,height:800),corridor:false,flat:false,level:0)
            for simple in [false,true] {
                let groups = frame.groups(simple:simple)
                let parts = groups[4]+groups[5]+groups[6]+groups[11]
                let faces = Dictionary(grouping:parts,by:{ $0.w })
                #expect(faces.count == 2)
                #expect(faces.values.allSatisfy { $0.count == 9 })
                #expect(groups[10].isEmpty)
            }
        }
    }
    @Test func shortcutsAndCatalog() throws {
        let slot = LibrarySlot(day:"",start:"08:30",end:"10:30")
        #expect(slot.target(30) == "09:00")
        #expect(slot.target(240) == "12:30")
        #expect(LibrarySlot(day:"",start:"23:30",end:"").target(30) == nil)
        let detail = try BookDetail("""
        <div class=catalog><p>作者：匿名</p><p>说明</p></div>
        <div class=tableLib><div class=tableCon><table>
        <tr><th>馆藏地</th><th>状态</th></tr><tr><td>一楼</td><td>可借</td></tr>
        <tr><td>二楼</td><td>已借</td></tr><tr><td colspan=2>原文</td></tr>
        </table></div></div>
        """)
        #expect(detail.fields.first?.1 == "匿名")
        #expect(detail.copies.count == 3)
        #expect(detail.copies.first?.last?.1 == "可借")
        #expect(detail.copies.last?.first?.1 == "原文")
    }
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
        #expect(frame.groups()[6].count == 1)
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
