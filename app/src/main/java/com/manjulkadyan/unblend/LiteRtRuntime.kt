package com.manjulkadyan.unblend

import android.content.Context
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.android.gms.common.Feature
import com.google.android.gms.common.api.OptionalModuleApi
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.android.gms.litert.LiteRt
import com.google.android.gms.litert.LiteRtDsl.initializationOptions
import com.google.android.gms.tasks.Tasks
import java.io.Closeable
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The software that runs AI models. It comes with Google Play services, so the app does not carry
 * its own copy. Every model in the app shares this one environment.
 */
object LiteRtRuntime {
    /** Play services may fetch its runtime on first use, which takes a while. */
    private const val TIMEOUT_SECONDS = 90L
    /** Longest wait for the GPU add-on. After it, models run on the processor until the app restarts. */
    private const val GPU_TIMEOUT_SECONDS = 20L

    /**
     * The GPU part of the runtime, which Play services installs separately. The library has no
     * public name for it. If this name ever changes, the check fails and nothing waits.
     */
    private val gpuAddOn = OptionalModuleApi { arrayOf(Feature("litert_gpu_dynamite", 1L)) }

    private var environment: Environment? = null

    /** Blocks until the runtime is ready. Never call it on the main thread. Throws when the phone has none. */
    @Synchronized
    fun environment(context: Context): Environment {
        environment?.let { return it }
        val app = context.applicationContext
        // Failing here only costs speed: without the add-on, models run on the processor.
        try {
            awaitGpuAddOn(app)
        } catch (e: InterruptedException) {
            throw e
        } catch (_: Exception) {
        }
        return Tasks.await(
            LiteRt.initialize(app, initializationOptions { setEnableGpu(true) }),
            TIMEOUT_SECONDS, TimeUnit.SECONDS,
        ).also { environment = it }
    }

    /**
     * Installs the GPU add-on if the phone does not have it yet, and waits for it. An environment
     * made without it never uses the GPU, even when the add-on arrives a moment later. Throws at
     * once when the phone cannot get it.
     */
    private fun awaitGpuAddOn(context: Context) {
        val client = ModuleInstall.getClient(context)
        val ended = CountDownLatch(1)
        val listener = InstallStatusListener { update ->
            when (update.installState) {
                InstallState.STATE_COMPLETED, InstallState.STATE_FAILED, InstallState.STATE_CANCELED -> ended.countDown()
            }
        }
        val request = ModuleInstallRequest.newBuilder().addApi(gpuAddOn).setListener(listener).build()
        try {
            val response = Tasks.await(client.installModules(request), GPU_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!response.areModulesAlreadyInstalled()) ended.await(GPU_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } finally {
            client.unregisterListener(listener)
        }
    }
}

/**
 * One AI model file, loaded on the GPU or on the processor. Creating it throws when the phone
 * cannot run it there, so the caller can try the other. Use it from one background thread at a time.
 */
class LiteRtModel(context: Context, file: File, gpu: Boolean) : Closeable {
    private val compiled = CompiledModel.create(
        file.absolutePath,
        if (gpu) {
            CompiledModel.Options(Accelerator.GPU)
        } else {
            CompiledModel.Options(Accelerator.CPU).apply {
                cpuOptions = CompiledModel.CpuOptions(Runtime.getRuntime().availableProcessors().coerceIn(1, 4), null, null)
            }
        },
        LiteRtRuntime.environment(context),
    )
    private val inputs = compiled.createInputBuffers()
    private val outputs = compiled.createOutputBuffers()

    /** Runs the model once. [values] and the result are in the order of the model's inputs and outputs. */
    fun run(values: List<FloatArray>): List<FloatArray> {
        require(values.size == inputs.size) { "Model has ${inputs.size} inputs" }
        inputs.forEachIndexed { i, buffer -> buffer.writeFloat(values[i]) }
        compiled.run(inputs, outputs)
        return outputs.map { it.readFloat() }
    }

    override fun close() {
        (inputs + outputs).forEach { it.close() }
        compiled.close()
    }
}
