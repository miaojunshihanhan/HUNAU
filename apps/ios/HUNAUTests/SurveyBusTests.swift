import Foundation
import Testing
@testable import HUNAU

@MainActor struct SurveyBusTests {
    @Test func submittedSurveyDeadline() {
        let active = SurveyRow(task:"a", title:"问卷", start:"", end:"2099-12-31 23:59:59", done:true)
        let closed = SurveyRow(task:"b", title:"问卷", start:"", end:"2000-01-01 00:00:00", done:true)
        #expect(active.status == 2 && !active.expired)
        #expect(closed.status == 2 && closed.expired)
    }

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
        let stopped = #"{"data":{"gps_data":[{"bus_id":1,"age":2,"status":2}]}}"#
        let parked = try Shuttle.decode(Data(stopped.utf8),old: fleet)
        #expect(parked.first?.parked == true)
        #expect(parked.first?.moved == fleet.first?.moved)
        let offline = #"{"data":{"offline_buses":[1],"gps_data":[{"bus_id":1,"age":2,"status":2}]}}"#
        let removed = try Shuttle.decode(Data(offline.utf8),old: parked)
        #expect(removed.first?.waiting == true)
        #expect(removed.first?.nextStop == nil)
        let empty = #"{"data":{"gps_data":[]}}"#
        let held = try Shuttle.decode(Data(empty.utf8),old: removed)
        #expect(held.first?.motion.start == removed.first?.motion.start)
        let bus = try #require(held.first)
        let before = try Shuttle.decode(Data(empty.utf8),old: held,now: bus.expiresAt.addingTimeInterval(-0.01))
        #expect(before.count == 1)
        let expired = try Shuttle.decode(Data(empty.utf8),old: before,now: bus.expiresAt)
        #expect(expired.isEmpty)
        let fresh = try Shuttle.decode(Data(sample.utf8),old: held,now: bus.expiresAt)
        #expect(fresh.first?.motion.start == fresh.first?.pos)
    }

    @Test func recoveryAndLabels() throws {
        let now = Date()
        let first = try #require(Shuttle.project(1,busLoop[9],180,8,nil))
        for direction in [1,-1] {
            let d = Double(direction)*loopLength*0.65
            let target = alongLoop(first.pos+d)
            let travel = try #require(Shuttle.project(1,target,.nan,0,first.hold(now)))
            #expect(abs(travel.motion.at(travel.moved)-first.pos) < 0.001)
            #expect(abs(travel.motion.at(travel.moved.addingTimeInterval(2))-travel.pos) < 0.001)
            #expect(!travel.motion.active(travel.moved.addingTimeInterval(2)))
        }
        let moving = try #require(Shuttle.project(1,alongLoop(first.pos+40),180,8,first))
        let paused = moving.suspendTracking(now.addingTimeInterval(2)).hold(now.addingTimeInterval(3))
        let aligned = try #require(Shuttle.project(1,alongLoop(moving.pos+10),0,8,paused))
        #expect(abs(aligned.motion.start-paused.motion.start) < 0.001 && !aligned.syncOnFix)
        #expect(abs(aligned.motion.at(aligned.moved.addingTimeInterval(2))-aligned.pos) < 0.001)
        let next = try #require(Shuttle.project(1,alongLoop(aligned.pos+12),0,8,aligned))
        #expect(next.motion.active(next.moved))
        let held = moving.hold(now.addingTimeInterval(2))
        let resumed = try #require(Shuttle.project(1,alongLoop(moving.pos+10),0,8,held))
        #expect(!resumed.waiting && resumed.direction == 1)
        let motion = resumed.motion
        #expect(abs(motion.start-held.motion.start) < 0.001)
        #expect(motion.velocity(motion.time) == 0)
        #expect(abs(motion.at(motion.time.addingTimeInterval(2))-resumed.pos) < 0.001)
        let repeated = try #require(Shuttle.project(1,resumed.point,0,8,resumed,now: motion.time.addingTimeInterval(0.5)))
        #expect(repeated.motion.time == motion.time)
        let middle = motion.time.addingTimeInterval(1)
        #expect(motion.velocity(middle) > 7.5)
        for offset in [20.0,-20.0,3.0] {
            let target = motion.at(middle)+offset
            let update = motion.to(target,middle)
            #expect(abs(update.velocity(middle)-motion.velocity(middle)) < 0.001)
            #expect(abs(update.at(middle)-motion.at(middle)) < 0.001)
            #expect(abs(update.duration-(offset == 3 ? 0.4 : 1.0)) < 0.001)
            #expect(abs(update.at(middle.addingTimeInterval(1))-target) < 0.001)
            #expect(abs(update.velocity(middle.addingTimeInterval(1))) < 0.001)
        }
        #expect(labelStops(9,1).count < labelStops(9,1.5).count)
        #expect(Set(labelStops(9,4)) == Set(busStops.keys))
    }

    @Test func routeMotion() {
        let now = Date()
        let motion = BusMotion(start: loopLength-10).to(10,now)
        let middle = now.addingTimeInterval(motion.duration/2)
        #expect(abs(motion.delta-20) < 0.001)
        #expect(alongLoop(motion.at(middle)).distance(busLoop[0]) < 0.001)
        let changed = motion.to(25,middle)
        #expect(changed.at(middle) == motion.at(middle))
        #expect(abs(changed.at(middle.addingTimeInterval(changed.duration+1))-25) < 0.001)
        #expect(!changed.active(middle.addingTimeInterval(changed.duration+1)))
        #expect(abs(BusMotion(start: 10).to(loopLength-10,now).delta+20) < 0.001)
        #expect(BusMotion(start: 0).to(1.49,now).delta == 0)
        let fast = BusMotion(start: 0).to(121,now)
        #expect(fast.at(now) == 0)
        #expect(abs(fast.at(now.addingTimeInterval(1))-60.5) < 0.001)
        #expect(abs(fast.at(now.addingTimeInterval(2))-121) < 0.001)
        #expect(abs(changed.velocity(middle)-motion.velocity(middle)) < 0.0001)
        #expect(abs(cos(busAngle(0,1)-busAngle(0,-1))+1) < 0.0001)
        let unknown = Shuttle.project(3,busLoop[0],.nan,0,nil)
        #expect(unknown?.nextStop == nil)
        #expect(Shuttle.project(3,busLoop[1],.nan,0,unknown)?.nextStop == 2)
    }

    @Test func mapAnchorAndTiles() {
        func view(_ camera: BusCamera) -> BusViewport {
            BusViewport(camera: camera,size: CGSize(width: 400,height: 380),top: 30)
        }
        let initial = view(BusCamera())
        let a = CGPoint(x: 120,y: 110), b = CGPoint(x: 133,y: 104)
        let zoom = view(initial.change(from: a,to: b,by: 2))
        let p = BusPoint(-200,237.5)
        #expect(abs(zoom.point(p).x-b.x) < 0.001)
        #expect(abs(zoom.point(p).y-b.y) < 0.001)
        let large = view(zoom.change(from: b,to: b,by: 9))
        let small = view(large.change(from: b,to: b,by: 0.01))
        #expect(large.camera.zoom == 4)
        #expect(small.camera.zoom == 0.72)
        for (i,v) in [small,zoom,large].enumerated() {
            #expect(!v.tiles.isEmpty)
            #expect(v.tiles.allSatisfy { $0.level == i+16 })
            #expect(Set(v.tiles).count == v.tiles.count)
        }
    }

    @Test func mapKeepsMovingBusThroughDirectionChanges() throws {
        let time = Date()
        let unknown = try #require(Shuttle.project(1,busLoop[9],.nan,0,nil))
        #expect(unknown.mapOpacity(1) == 1)
        var bus = try #require(Shuttle.project(1,busLoop[9],180,12,nil,now: time))
        let start = bus.pos
        for (i,d) in [20,10,-10,0,20].enumerated() {
            let now = time.addingTimeInterval(Double(i+1)*0.5)
            let before = bus.motion
            bus = try #require(Shuttle.project(1,alongLoop(start+Double(d)),0,8,bus,now: now))
            let reverse = (2...3).contains(i)
            #expect(bus.mapOpacity(1) == (reverse ? 0.6 : 1))
            #expect(bus.mapOpacity(-1) == (reverse ? 1 : 0.6))
            #expect(abs(before.at(now)-bus.motion.at(now)) < 0.000001)
            #expect(abs(before.velocity(now)-bus.motion.velocity(now)) < 0.000001)
        }
    }

    @Test func stableDirectionAndActualTurn() throws {
        var bus = try #require(Shuttle.project(1,busLoop[9],180,12,nil))
        let start = bus.pos
        for (i,d) in [2,4,6,8,-12,10,12,-18,-18,15].enumerated() {
            let heading: Double = i.isMultiple(of: 2) ? 0 : 180
            let p = alongLoop(start+Double(d))
            bus = try #require(Shuttle.project(1,p,heading,10,bus))
            #expect(bus.direction == 1)
            #expect(bus.motion.delta >= 0)
        }
        #expect(abs(bus.pos-start-15) < 0.001)
        let first = try #require(Shuttle.project(1,alongLoop(start-4),0,8,bus))
        #expect(first.direction == 1)
        let reversed = try #require(Shuttle.project(1,alongLoop(start-16),0,8,first))
        #expect(reversed.direction == -1)
        #expect(Shuttle.project(1,alongLoop(start-18),180,10,reversed)?.direction == -1)
    }

    @Test func railBetweenStations() throws {
        let order = [2,4,5,6,9,10,11,15,16,17,21,0]
        let forward = BusRail(order,1)
        let reverse = BusRail([2]+Array(order.dropFirst().reversed()),-1)
        func pos(_ i: Int) throws -> Double {
            try #require(Shuttle.project(1,busLoop[i],.nan,0,nil)).pos
        }
        let a = try pos(9), b = try pos(10)
        #expect(forward.index(at: a+3) == 4)
        for fraction in [0.25,0.5,0.75] {
            let d = a+(b-a)*fraction
            #expect(abs(forward.index(at: d)-(4+fraction)) < 0.0001)
            #expect(abs(reverse.index(at: d)-(8-fraction)) < 0.0001)
        }
        let seam = (try pos(21)+loopLength)/2
        #expect(abs(forward.index(at: seam)-10.5) < 0.0001)
        #expect(abs(reverse.index(at: seam)-1.5) < 0.0001)
        let end = try pos(2)-2
        #expect(forward.index(at: end) == 12)
        let now = Date()
        let motion = BusMotion(start: a,delta: 100,time: now)
        let sample = motion.at(now.addingTimeInterval(motion.duration/2))
        #expect(abs(forward.index(at: sample)-(4+50/(b-a))) < 0.0001)
    }

    @Test func previewAngles() {
        let view = ShuttleOrbit()
        let size = CGSize(width: 250,height: 160)
        let turned = view.drag(CGSize(width: 250,height: -200),in: size)
        #expect(abs(turned.yaw-view.yaw+2*Double.pi) < 0.0001)
        let right = view.drag(CGSize(width: 62.5,height: 0),in: size)
        let left = view.drag(CGSize(width: -62.5,height: 0),in: size)
        #expect(abs(right.yaw-view.yaw+Double.pi/2) < 0.0001)
        #expect(abs(left.yaw-view.yaw-Double.pi/2) < 0.0001)
        #expect(turned.tilt == 0.32)
        #expect(view.drag(CGSize(width: 0,height: 200),in: size).tilt == 0.88)
    }
}
