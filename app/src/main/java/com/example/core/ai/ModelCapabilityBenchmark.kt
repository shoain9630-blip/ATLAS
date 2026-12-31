package com.example.core.ai

/** Small deterministic smoke suite. Scores instruction compliance across three task types; it is not a general intelligence rating. */
data class ModelCapabilityCase(
    val id: String,
    val capability: String,
    val prompt: String,
    val expectedFragment: String
)

object ModelCapabilityBenchmark {
    val cases = listOf(
        ModelCapabilityCase(
            id = "reasoning",
            capability = "Reasoning",
            prompt = "Calculate 17 + 25. Reply with the number 42.",
            expectedFragment = "42"
        ),
        ModelCapabilityCase(
            id = "coding",
            capability = "Coding",
            prompt = "Write this Kotlin function declaration exactly: fun atlasAdd(a: Int, b: Int): Int = a + b",
            expectedFragment = "fun atlasAdd"
        ),
        ModelCapabilityCase(
            id = "instruction",
            capability = "Instruction following",
            prompt = "Respond with exactly this token and nothing else: ATLAS_BENCHMARK_OK",
            expectedFragment = "ATLAS_BENCHMARK_OK"
        )
    )

    fun score(passedCaseIds: Set<String>): Int =
        (passedCaseIds.intersect(cases.map { it.id }.toSet()).size * 100) / cases.size
}
