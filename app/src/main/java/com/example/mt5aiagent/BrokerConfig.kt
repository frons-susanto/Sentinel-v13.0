package com.example.mt5aiagent

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "brokers")
data class BrokerConfig(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val brokerName: String = "",
    val packageName: String = "",
    val role: String = "SLAVE" 
)
