//
//  Item.swift
//  HUNAU
//
//  Created by Mac on 2026/12/19.
//

import Foundation
import SwiftData

@Model
final class Item {
    var timestamp: Date
    
    init(timestamp: Date) {
        self.timestamp = timestamp
    }
}
