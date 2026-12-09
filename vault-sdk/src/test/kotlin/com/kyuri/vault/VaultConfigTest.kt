package com.kyuri.vault

import com.kyuri.vault.policy.KdfParams
import com.kyuri.vault.policy.SecurityPolicy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class VaultConfigTest {
    private fun policy(
        firstWait: Duration = 30.seconds,
        iterations: Int = 3,
    ) = SecurityPolicy(
        lockoutSchedule = listOf(firstWait) + SecurityPolicy.DEFAULT.lockoutSchedule.drop(1),
        kdf = KdfParams(65_536, iterations, 1),
    )

    @Test
    fun `default configuration uses the default policy and database name`() {
        val config = VaultConfig()

        assertEquals(SecurityPolicy.DEFAULT, config.policy)
        assertEquals("kyuri_vault.db", config.databaseName)
    }

    @Test
    fun `built twice from the same values it is equal with the same hash code`() {
        val first = VaultConfig(policy(), "kyuri_vault.db")
        val second = VaultConfig(policy(), "kyuri_vault.db")

        assertNotSame(first, second)
        assertNotSame(first.policy, second.policy)
        assertNotSame(first.policy.lockoutSchedule, second.policy.lockoutSchedule)
        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertEquals(VaultConfig(), VaultConfig(SecurityPolicy(), "kyuri_vault.db"))
    }

    @Test
    fun `one lockout wait different makes them unequal`() {
        assertNotEquals(VaultConfig(policy()), VaultConfig(policy(firstWait = 31.seconds)))
        val lastChanged = SecurityPolicy.DEFAULT.lockoutSchedule.dropLast(1) + 61.minutes
        assertNotEquals(
            VaultConfig(),
            VaultConfig(SecurityPolicy(lockoutSchedule = lastChanged)),
        )
    }

    @Test
    fun `database name different makes them unequal`() {
        assertNotEquals(VaultConfig(databaseName = "a.db"), VaultConfig(databaseName = "b.db"))
    }

    @Test
    fun `nested kdf iterations different makes them unequal`() {
        assertNotEquals(VaultConfig(policy(iterations = 3)), VaultConfig(policy(iterations = 4)))
    }

    @Test
    fun `no property of the configuration types is an array`() {
        val types: List<Class<*>> = listOf(VaultConfig::class.java, SecurityPolicy::class.java, KdfParams::class.java)
        types.forEach { type ->
            // Backing fields cover every stored property; getters cover computed ones.
            type.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.forEach { field ->
                assertFalse(field.type.isArray, "${type.simpleName}.${field.name} is an array: equality is by identity")
            }
            val getters = type.declaredMethods.filter { it.parameterCount == 0 && !Modifier.isStatic(it.modifiers) }
            getters.forEach { method ->
                assertFalse(method.returnType.isArray, "${type.simpleName}.${method.name}() returns an array")
            }
        }
    }
}
