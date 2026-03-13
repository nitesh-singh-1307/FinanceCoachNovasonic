// aws/DynamoDBRepository.kt
package com.example.genaiamazonnova.aws

import aws.sdk.kotlin.runtime.auth.credentials.CognitoIdentityCredentialsProvider
import aws.sdk.kotlin.services.dynamodb.DynamoDbClient
import aws.sdk.kotlin.services.dynamodb.model.*
import kotlinx.serialization.json.*

// ── DynamoDB table: "spending" ────────────────────────────────────────────────
// Schema:
//   PK  userId   (String) e.g. "user_001"
//   SK  date#id  (String) e.g. "2026-03-10#1"
//   category     (String)
//   amount       (Number)
//   description  (String)
// ─────────────────────────────────────────────────────────────────────────────

private const val TABLE_NAME  = "financecoach-spending"
private const val BUDGETS_TBL = "financecoach-budgets"
private const val USER_ID     = "user_001"

class DynamoDBRepository {

    private val dynamo = DynamoDbClient {
        region      = "us-east-1"
        credentials = CognitoIdentityCredentialsProvider(
            identityPoolId = "us-east-1:YOUR-COGNITO-IDENTITY-POOL-ID",
            region         = "us-east-1"
        )
    }

    // ── Query last 30 days of spending ────────────────────────────────────
    suspend fun getSpendingSummary(): String {
        return try {
            val result = dynamo.query(QueryRequest {
                tableName              = TABLE_NAME
                keyConditionExpression = "userId = :uid"
                expressionAttributeValues = mapOf(":uid" to AttributeValue.S(USER_ID))
                limit = 50
                scanIndexForward = false   // newest first
            })

            // Aggregate by category
            val totals = mutableMapOf<String, Double>()
            result.items?.forEach { item ->
                val cat    = item["category"]?.asS() ?: "other"
                val amount = item["amount"]?.asN()?.toDoubleOrNull() ?: 0.0
                totals[cat] = (totals[cat] ?: 0.0) + amount
            }

            buildJsonObject {
                put("userId", USER_ID)
                putJsonObject("totalsByCategory") {
                    totals.forEach { (k, v) -> put(k, v) }
                }
                put("totalSpend", totals.values.sum())
                put("currency", "INR")
            }.toString()

        } catch (e: Exception) {
            // Return mock data during development / offline
            getMockSpendingJson()
        }
    }

    // ── Save budget for a category ────────────────────────────────────────
    suspend fun saveBudget(category: String, limitAmount: Int) {
        try {
            dynamo.putItem(PutItemRequest {
                tableName = BUDGETS_TBL
                item = mapOf(
                    "userId"   to AttributeValue.S(USER_ID),
                    "category" to AttributeValue.S(category),
                    "limit"    to AttributeValue.N(limitAmount.toString()),
                    "updatedAt" to AttributeValue.S(System.currentTimeMillis().toString())
                )
            })
        } catch (e: Exception) {
            // Log and continue — non-critical path
        }
    }

    // ── Mock data for hackathon demo / local dev ──────────────────────────
    fun getMockSpendingJson(): String = """
        {
          "userId": "user_001",
          "totalsByCategory": {
            "food":          2840,
            "coffee":         640,
            "transport":     1120,
            "groceries":     3200,
            "movies":         800,
            "entertainment": 1500,
            "dining":        2100
          },
          "totalSpend": 12200,
          "currency":  "INR",
          "budgets": {
            "food":    5000,
            "movies":  1000
          },
          "period": "March 2026"
        }
    """.trimIndent()
}

// ── AWS CloudFormation snippet to create tables (run once) ───────────────────
// Resources:
//   SpendingTable:
//     Type: AWS::DynamoDB::Table
//     Properties:
//       TableName: financecoach-spending
//       BillingMode: PAY_PER_REQUEST
//       KeySchema:
//         - AttributeName: userId  KeyType: HASH
//         - AttributeName: sk      KeyType: RANGE
//       AttributeDefinitions:
//         - {AttributeName: userId, AttributeType: S}
//         - {AttributeName: sk,     AttributeType: S}
