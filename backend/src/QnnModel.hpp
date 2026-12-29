#ifndef QNNMODEL_HPP
#define QNNMODEL_HPP

#include <HTP/QnnHtpContext.h>
#include <HTP/QnnHtpDevice.h>
#include <dlfcn.h>
#include <inttypes.h>

#include <Config.hpp>
#include <QnnSampleApp.hpp>
#include <QnnTypeMacros.hpp>
#include <cstring>
#include <fstream>
#include <iostream>
#include <map>
#include <set>
#include <vector>

#include "DataUtil.hpp"
#include "Logger.hpp"
#include "SDUtils.hpp"
#include "UpscalerFit.hpp"
#include "StartNoise.hpp"
#include "TensorIo.hpp"

using namespace qnn::tools::sample_app;

class QnnModel : public QnnSampleApp {
 public:
  Qnn_Tensor_t *inputs = nullptr;
  Qnn_Tensor_t *outputs = nullptr;
  void *m_modelHandle = nullptr;
  bool anima_io_logged_ = false;
  QnnModel(QnnFunctionPointers qnnFunctionPointers, std::string inputListPaths,
           std::string opPackagePaths, void *backendHandle,
           std::string outputPath = s_defaultOutputPath, bool debug = false,
           qnn::tools::iotensor::OutputDataType outputDataType =
               qnn::tools::iotensor::OutputDataType::FLOAT_ONLY,
           qnn::tools::iotensor::InputDataType inputDataType =
               qnn::tools::iotensor::InputDataType::FLOAT,
           ProfilingLevel profilingLevel = ProfilingLevel::OFF,
           bool dumpOutputs = false, std::string cachedBinaryPath = "",
           std::string saveBinaryName = "")
      : QnnSampleApp(qnnFunctionPointers, inputListPaths, opPackagePaths,
                     backendHandle, outputPath, debug, outputDataType,
                     inputDataType, profilingLevel, dumpOutputs,
                     cachedBinaryPath, saveBinaryName) {}

  // --- HTP spill-fill buffer sharing across contexts (group registration) ---
  // When enabled, this context joins a group that shares a single HTP
  // spill-fill scratch buffer instead of each context allocating its own.
  // The first model in the group passes firstHandle == nullptr (it becomes the
  // group head); every subsequent model passes the head's context handle
  // (getContextHandle()). `maxBytes` must be >= the largest spill-fill
  // requirement among all models in the group; only the head's value is
  // honored by the backend. Must be called BEFORE initialize()/createFromBinary
  // so the config is in place when the context is created.
  // NOTE: old (pre-2.35) context binaries report spillFillBufferSize == 0 in
  // their metadata, so the size cannot be read back from them: it must be
  // supplied here explicitly.
  void setSpillFillGroup(uint64_t maxBytes, Qnn_ContextHandle_t firstHandle) {
    if (maxBytes == 0) return;  // disabled: leave m_contextConfig untouched
    m_sfHtpConfig.option =
        QNN_HTP_CONTEXT_CONFIG_OPTION_REGISTER_MULTI_CONTEXTS;
    m_sfHtpConfig.groupRegistration.firstGroupHandle = firstHandle;
    m_sfHtpConfig.groupRegistration.maxSpillFillBuffer = maxBytes;
    m_sfCtxConfig.option = QNN_CONTEXT_CONFIG_OPTION_CUSTOM;
    m_sfCtxConfig.customConfig = &m_sfHtpConfig;
    m_sfCtxConfigPtrs[0] = &m_sfCtxConfig;
    m_sfCtxConfigPtrs[1] = nullptr;
    // Consumed by QnnSampleApp::createFromBinary / QnnModel::createFromBuffer.
    m_contextConfig = m_sfCtxConfigPtrs;
  }

  // Valid only after a successful initialize()/createFromBinary(): the QNN
  // context handle, used as the group head reference for the other models.
  Qnn_ContextHandle_t getContextHandle() const { return m_context; }

  // Queries the HTP backend for this context's real spill-fill scratch
  // requirement (bytes). Valid only after the context is created. Returns 0 if
  // the query is unavailable/fails. Use this to discover the right value for
  // setSpillFillGroup() instead of guessing: note the spillFillBufferSize in
  // the binary metadata is 0 for pre-2.35 binaries, but this runtime query
  // returns the true requirement.
  uint64_t querySpillFillSize() const {
    if (m_context == nullptr ||
        m_qnnFunctionPointers.qnnInterface.contextGetProperty == nullptr)
      return 0;
    QnnHtpContext_CustomProperty_t custom{};
    custom.option = QNN_HTP_CONTEXT_GET_PROP_MAX_SPILLFILL_BUFFER_SIZE;
    QnnContext_Property_t prop{};
    prop.option = QNN_CONTEXT_PROPERTY_OPTION_CUSTOM;
    prop.customProperty = &custom;
    QnnContext_Property_t *props[2] = {&prop, nullptr};
    if (QNN_SUCCESS !=
        m_qnnFunctionPointers.qnnInterface.contextGetProperty(m_context, props))
      return 0;
    return custom.spillfillBufferSize;
  }

  ~QnnModel() {
    // Tear down per-graph input/output tensors first (allocated lazily by
    // setupInputAndOutputTensors). Must run before freeContext() since it
    // relies on graphsInfo for tensor counts.
    if ((inputs != nullptr || outputs != nullptr) && m_graphsInfo != nullptr &&
        m_graphsCount > 0) {
      m_ioTensor.tearDownInputAndOutputTensors(
          inputs, outputs, (*m_graphsInfo)[0].numInputTensors,
          (*m_graphsInfo)[0].numOutputTensors);
    }
    inputs = nullptr;
    outputs = nullptr;

    // freeContext() is not idempotent: only call when graphs are still alive.
    if (m_graphsInfo != nullptr) {
      freeContext();
    }
    freeDevice();
    terminateBackend();
    if (m_modelHandle != nullptr) {
      dlclose(m_modelHandle);
      m_modelHandle = nullptr;
    }
  }

  StatusCode enablePerformaceMode() {
    uint32_t powerConfigId;
    uint32_t deviceId = 0;
    uint32_t coreId = 0;
    auto qnnInterface = m_qnnFunctionPointers.qnnInterface;

    QnnDevice_Infrastructure_t deviceInfra = nullptr;
    Qnn_ErrorHandle_t devErr =
        qnnInterface.deviceGetInfrastructure(&deviceInfra);
    if (devErr != QNN_SUCCESS) {
      QNN_ERROR("device error");
      return StatusCode::FAILURE;
    }
    QnnHtpDevice_Infrastructure_t *htpInfra =
        static_cast<QnnHtpDevice_Infrastructure_t *>(deviceInfra);
    QnnHtpDevice_PerfInfrastructure_t perfInfra = htpInfra->perfInfra;
    Qnn_ErrorHandle_t perfInfraErr =
        perfInfra.createPowerConfigId(deviceId, coreId, &powerConfigId);
    if (perfInfraErr != QNN_SUCCESS) {
      QNN_ERROR("createPowerConfigId failed");
      return StatusCode::FAILURE;
    }
    QnnHtpPerfInfrastructure_PowerConfig_t rpcControlLatency;
    memset(&rpcControlLatency, 0, sizeof(rpcControlLatency));
    rpcControlLatency.option =
        QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_RPC_CONTROL_LATENCY;
    rpcControlLatency.rpcControlLatencyConfig = 100;
    const QnnHtpPerfInfrastructure_PowerConfig_t *powerConfigs1[] = {
        &rpcControlLatency, NULL};
    perfInfraErr = perfInfra.setPowerConfig(powerConfigId, powerConfigs1);
    if (perfInfraErr != QNN_SUCCESS) {
      QNN_ERROR("setPowerConfig failed");
      return StatusCode::FAILURE;
    }

    QnnHtpPerfInfrastructure_PowerConfig_t rpcPollingTime;
    memset(&rpcPollingTime, 0, sizeof(rpcPollingTime));
    rpcPollingTime.option =
        QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_RPC_POLLING_TIME;
    rpcPollingTime.rpcPollingTimeConfig = 9999;
    const QnnHtpPerfInfrastructure_PowerConfig_t *powerConfigs2[] = {
        &rpcPollingTime, NULL};
    perfInfraErr = perfInfra.setPowerConfig(powerConfigId, powerConfigs2);
    if (perfInfraErr != QNN_SUCCESS) {
      QNN_ERROR("setPowerConfig failed");
      return StatusCode::FAILURE;
    }

    QnnHtpPerfInfrastructure_PowerConfig_t powerConfig;
    memset(&powerConfig, 0, sizeof(powerConfig));
    powerConfig.option = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_DCVS_V3;
    powerConfig.dcvsV3Config.dcvsEnable = 0;
    powerConfig.dcvsV3Config.setDcvsEnable = 1;
    powerConfig.dcvsV3Config.contextId = powerConfigId;
    powerConfig.dcvsV3Config.powerMode =
        QNN_HTP_PERF_INFRASTRUCTURE_POWERMODE_PERFORMANCE_MODE;
    powerConfig.dcvsV3Config.setSleepLatency = 1;
    powerConfig.dcvsV3Config.setBusParams = 1;
    powerConfig.dcvsV3Config.setCoreParams = 1;
    powerConfig.dcvsV3Config.sleepDisable = 1;
    powerConfig.dcvsV3Config.setSleepDisable = 1;
    powerConfig.dcvsV3Config.sleepLatency = 40;
    powerConfig.dcvsV3Config.busVoltageCornerMin =
        DCVS_VOLTAGE_VCORNER_MAX_VOLTAGE_CORNER;
    powerConfig.dcvsV3Config.busVoltageCornerTarget =
        DCVS_VOLTAGE_VCORNER_MAX_VOLTAGE_CORNER;
    powerConfig.dcvsV3Config.busVoltageCornerMax =
        DCVS_VOLTAGE_VCORNER_MAX_VOLTAGE_CORNER;
    powerConfig.dcvsV3Config.coreVoltageCornerMin =
        DCVS_VOLTAGE_VCORNER_MAX_VOLTAGE_CORNER;
    powerConfig.dcvsV3Config.coreVoltageCornerTarget =
        DCVS_VOLTAGE_VCORNER_MAX_VOLTAGE_CORNER;
    powerConfig.dcvsV3Config.coreVoltageCornerMax =
        DCVS_VOLTAGE_VCORNER_MAX_VOLTAGE_CORNER;
    const QnnHtpPerfInfrastructure_PowerConfig_t *powerConfigs3[] = {
        &powerConfig, NULL};
    perfInfraErr = perfInfra.setPowerConfig(powerConfigId, powerConfigs3);
    if (perfInfraErr != QNN_SUCCESS) {
      QNN_ERROR("setPowerConfig failed");
      return StatusCode::FAILURE;
    }

    QnnHtpPerfInfrastructure_PowerConfig_t adaptivePollingTime;
    memset(&adaptivePollingTime, 0, sizeof(adaptivePollingTime));
    adaptivePollingTime.option =
        QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_ADAPTIVE_POLLING_TIME;
    adaptivePollingTime.adaptivePollingTimeConfig = 1000;
    const QnnHtpPerfInfrastructure_PowerConfig_t *powerConfigs4[] = {
        &adaptivePollingTime, NULL};
    perfInfraErr = perfInfra.setPowerConfig(powerConfigId, powerConfigs4);
    if (perfInfraErr != QNN_SUCCESS) {
      QNN_ERROR("setPowerConfig failed");
      return StatusCode::FAILURE;
    }

    return StatusCode::SUCCESS;
  }

  // `latent_in_ch` is the channel count of the UNet's *input* tensor. It is 4
  // for every txt2img/img2img graph, and 9 for an SD1.5-inpainting graph, whose
  // conv_in takes [noisy latent 4 | mask 1 | masked-image latent 4]. The output
  // is always 4 channels, and is sized from the graph's own output tensor, so
  // only the input stride varies. Defaulted, so existing callers are unchanged.
  StatusCode executeUnetGraphs(float *latents, int timestep,
                               float *text_embedding, float *latents_pred,
                               int latent_in_ch = 4) {
    auto returnStatus = StatusCode::SUCCESS;

    size_t graphIdx = 0;
    QNN_DEBUG("Starting unet execution for graphIdx: %d", graphIdx);

    // set input/output tensor
    if (inputs == nullptr || outputs == nullptr) {
      if (qnn::tools::iotensor::StatusCode::SUCCESS !=
          m_ioTensor.setupInputAndOutputTensors(&inputs, &outputs,
                                                (*m_graphsInfo)[graphIdx])) {
        QNN_ERROR(
            "Error in setting up Input and output Tensors for graphIdx: %d",
            graphIdx);
        returnStatus = StatusCode::FAILURE;
        return returnStatus;
      }
    }
    auto graphInfo = (*m_graphsInfo)[graphIdx];

    // Three tensors for a plain or inpainting graph (sample, timestamp,
    // text_embedding -- inpainting only widens `sample`); a template UNet adds
    // named LoRA / ControlNet inputs after them (writeExtraInputs).
    if (graphInfo.numInputTensors < 3) {
      QNN_ERROR("Expecting at least 3 input tensors, got %d",
                graphInfo.numInputTensors);
      returnStatus = StatusCode::FAILURE;
      return returnStatus;
    }
    if (graphInfo.numInputTensors > 3 && !writeExtraInputs(graphInfo))
      return StatusCode::FAILURE;

    // latents
    {
      uint16_t *latents_uint16 =
          static_cast<uint16_t *>(QNN_TENSOR_GET_CLIENT_BUF(inputs[0]).data);
      int elementCount = 1 * latent_in_ch * sample_width * sample_height;
      // nightmare (041): the UNet is built at ONE size (the --patch launch). A request of
      // another size quantized its count into a smaller tensor, and the prediction below was
      // read back at the graph's count into the request's buffer: /sample at 768 on a 512
      // launch was a SIGSEGV (README 029). Refused here, on every path that runs the UNet.
      if (!vaeCountsMatch(inputs[0], (size_t)elementCount, "unet sample") ||
          !vaeCountsMatch(outputs[0], (size_t)4 * sample_width * sample_height, "unet prediction"))
        return StatusCode::FAILURE;
      qnn::tools::datautil::floatToTfN(
          latents_uint16, latents,
          inputs[0].v1.quantizeParams.scaleOffsetEncoding.offset,
          inputs[0].v1.quantizeParams.scaleOffsetEncoding.scale, elementCount);
    }

    // position/timestep
    {
      int32_t *positionData =
          static_cast<int32_t *>(QNN_TENSOR_GET_CLIENT_BUF(inputs[1]).data);
      positionData[0] = timestep;
    }

    // text_embedding
    {
      uint16_t *text_embedding_uint16 =
          static_cast<uint16_t *>(QNN_TENSOR_GET_CLIENT_BUF(inputs[2]).data);
      int elementCount = 1 * 77 * text_embedding_size;
      qnn::tools::datautil::floatToTfN(
          text_embedding_uint16, text_embedding,
          inputs[2].v1.quantizeParams.scaleOffsetEncoding.offset,
          inputs[2].v1.quantizeParams.scaleOffsetEncoding.scale, elementCount);
    }

    // execute graph
    QNN_DEBUG("Executing unet graph: %d", graphIdx);
    auto start_time = std::chrono::high_resolution_clock::now();

    auto executeStatus = m_qnnFunctionPointers.qnnInterface.graphExecute(
        graphInfo.graph, inputs, graphInfo.numInputTensors, outputs,
        graphInfo.numOutputTensors, m_profileBackendHandle, nullptr);

    auto end_time = std::chrono::high_resolution_clock::now();
    int duration = std::chrono::duration_cast<std::chrono::milliseconds>(
                       end_time - start_time)
                       .count();
    QNN_INFO("unet graph execution time: %d ms", duration);

    if (QNN_GRAPH_NO_ERROR != executeStatus) {
      returnStatus = StatusCode::FAILURE;
      QNN_ERROR("unet graph execution failed!");
    }

    // get output
    if (StatusCode::SUCCESS == returnStatus) {
      if (qnn::tools::iotensor::StatusCode::SUCCESS !=
          m_ioTensor.convertToFloatInto(latents_pred, &outputs[0])) {
        returnStatus = StatusCode::FAILURE;
        return returnStatus;
      }
    }

    return returnStatus;
  }

  // A VAE or UNet context comes in more than one I/O contract: xororz's
  // quantized UFIXED_16 tensors, npuforge's FLOAT_32 (fp16 inside), and on a
  // chip with no fp16 (soc 85) an SDXL graph with UFIXED_16 IO. The type is
  // read off the tensor (TensorIo.hpp): FLOAT_32 is copied, UFIXED_16/8
  // quantized through the tensor's own scale and offset, INT_32 cast. A type,
  // size or encoding it cannot convert is refused with a log line, never
  // copied past the end of a buffer.
  static tensorio::View ioView(const Qnn_Tensor_t &t) {
    tensorio::View v;
    const Qnn_DataType_t dt = QNN_TENSOR_GET_DATA_TYPE(t);
    v.rawType = (unsigned)dt;
    switch (dt) {
      case QNN_DATATYPE_FLOAT_32: v.kind = tensorio::Kind::Float32; break;
      case QNN_DATATYPE_UFIXED_POINT_16: v.kind = tensorio::Kind::UFixed16; break;
      case QNN_DATATYPE_UFIXED_POINT_8: v.kind = tensorio::Kind::UFixed8; break;
      case QNN_DATATYPE_INT_32: v.kind = tensorio::Kind::Int32; break;
      default: v.kind = tensorio::Kind::Other; break;
    }
    const Qnn_ClientBuffer_t buf = QNN_TENSOR_GET_CLIENT_BUF(t);
    v.data = buf.data;
    v.bytes = buf.dataSize;
    v.elems = tensorElems(t);
    const Qnn_QuantizeParams_t qp = QNN_TENSOR_GET_QUANT_PARAMS(t);
    v.scaleOffset =
        qp.quantizationEncoding == QNN_QUANTIZATION_ENCODING_SCALE_OFFSET;
    v.scale = qp.scaleOffsetEncoding.scale;
    v.offset = qp.scaleOffsetEncoding.offset;
    return v;
  }

  static bool writeTensorFloats(Qnn_Tensor_t &t, const float *src, size_t n,
                                const char *what) {
    const tensorio::View v = ioView(t);
    const tensorio::Status s = tensorio::write(v, src, n);
    if (s == tensorio::Status::Ok) return true;
    char msg[256];
    tensorio::explain(s, v, n, what, msg, sizeof msg);
    QNN_ERROR("%s", msg);
    return false;
  }

  bool readTensorFloats(float *dst, Qnn_Tensor_t *t, size_t n,
                        const char *what) {
    const tensorio::View v = ioView(*t);
    const tensorio::Status s = tensorio::read(v, dst, n);
    if (s == tensorio::Status::Ok) return true;
    // A type TensorIo does not convert (UINT_*, INT_8/16/64, BOOL_8): the
    // SDK's own cast, as readVaeOutput always did. Unsupported comes only
    // after the count matched, so it writes exactly n floats into dst.
    if (s == tensorio::Status::Unsupported &&
        qnn::tools::iotensor::StatusCode::SUCCESS ==
            m_ioTensor.convertToFloatInto(dst, t))
      return true;
    char msg[256];
    tensorio::explain(s, v, n, what, msg, sizeof msg);
    QNN_ERROR("%s", msg);
    return false;
  }

  // Sized from the graph's own dimensions, like convertToFloatInto, so a tile
  // or resolution that differs from output_/sample_width cannot overrun.
  static size_t tensorElementCount(const Qnn_Tensor_t &t) {
    size_t n = 1;
    for (uint32_t i = 0; i < t.v1.rank; ++i) n *= t.v1.dimensions[i];
    return n;
  }

  // nightmare (041): the graph's element count must EQUAL the caller's buffer, which is sized
  // from the Config.hpp globals (the request). A mismatch overran one side in every path: the
  // float copy read the graph's count out of a smaller request buffer, the quantized one wrote
  // the request's count into a smaller graph tensor, and readVaeOutput wrote the graph's count
  // into a smaller destination. /vae_decode at 256x256 on a 512 graph was a heap overrun.
  static bool vaeCountsMatch(const Qnn_Tensor_t &t, size_t want, const char *what) {
    const size_t have = tensorElementCount(t);
    if (have == want) return true;
    QNN_ERROR("%s: the graph holds %zu elements, the request %zu (a size this model was not built for)",
              what, have, want);
    return false;
  }

  // Every VAE (SD 1.5 and SDXL) reads and writes through these two. A FLOAT_32
  // tensor is the same memcpy of the same count as before; UFIXED_16 is the
  // SDK's floatToTfN / tfNToFloat arithmetic (TensorIo.hpp).
  static bool writeVaeInput(Qnn_Tensor_t &t, const float *src,
                            size_t elementCount,
                            const char *what = "vae input") {
    if (!vaeCountsMatch(t, elementCount, what)) return false;
    return writeTensorFloats(t, src, elementCount, what);
  }

  bool readVaeOutput(float *dst, Qnn_Tensor_t *t, size_t want,
                     const char *what = "vae output") {
    if (!vaeCountsMatch(*t, want, what)) return false;
    return readTensorFloats(dst, t, want, what);
  }

  StatusCode executeVaeEncoderGraphs(float *pixel_values, float *mean,
                                     float *std) {
    auto returnStatus = StatusCode::SUCCESS;

    size_t graphIdx = 0;
    QNN_DEBUG("Starting vae encoder execution for graphIdx: %d", graphIdx);

    // set input/output tensor
    if (inputs == nullptr || outputs == nullptr) {
      if (qnn::tools::iotensor::StatusCode::SUCCESS !=
          m_ioTensor.setupInputAndOutputTensors(&inputs, &outputs,
                                                (*m_graphsInfo)[graphIdx])) {
        QNN_ERROR(
            "Error in setting up Input and output Tensors for graphIdx: %d",
            graphIdx);
        returnStatus = StatusCode::FAILURE;
        return returnStatus;
      }
    }
    auto graphInfo = (*m_graphsInfo)[graphIdx];

    if (graphInfo.numInputTensors != 1) {
      QNN_ERROR("Expecting 1 input tensors, got %d", graphInfo.numInputTensors);
      returnStatus = StatusCode::FAILURE;
      return returnStatus;
    }

    // pixel_values
    if (!writeVaeInput(inputs[0], pixel_values, 1 * 3 * output_width * output_height))
      return StatusCode::FAILURE;

    // execute graph
    QNN_DEBUG("Executing vae encoder graph: %d", graphIdx);
    auto start_time = std::chrono::high_resolution_clock::now();

    auto executeStatus = m_qnnFunctionPointers.qnnInterface.graphExecute(
        graphInfo.graph, inputs, graphInfo.numInputTensors, outputs,
        graphInfo.numOutputTensors, m_profileBackendHandle, nullptr);

    auto end_time = std::chrono::high_resolution_clock::now();
    int duration = std::chrono::duration_cast<std::chrono::milliseconds>(
                       end_time - start_time)
                       .count();
    QNN_INFO("vae encoder graph execution time: %d ms", duration);

    if (QNN_GRAPH_NO_ERROR != executeStatus) {
      returnStatus = StatusCode::FAILURE;
      QNN_ERROR("vae encoder graph execution failed!");
    }

    // get output
    if (StatusCode::SUCCESS == returnStatus) {
      const size_t lat = (size_t)4 * sample_width * sample_height;
      if (!readVaeOutput(mean, &outputs[0], lat) ||
          !readVaeOutput(std, &outputs[1], lat)) {
        returnStatus = StatusCode::FAILURE;
        return returnStatus;
      }
    }
    return returnStatus;
  }

  StatusCode executeVaeDecoderGraphs(float *latents, float *pixel_values) {
    auto returnStatus = StatusCode::SUCCESS;

    size_t graphIdx = 0;
    QNN_DEBUG("Starting vae decoder execution for graphIdx: %d", graphIdx);

    // set input/output tensor
    if (inputs == nullptr || outputs == nullptr) {
      if (qnn::tools::iotensor::StatusCode::SUCCESS !=
          m_ioTensor.setupInputAndOutputTensors(&inputs, &outputs,
                                                (*m_graphsInfo)[graphIdx])) {
        QNN_ERROR(
            "Error in setting up Input and output Tensors for graphIdx: %d",
            graphIdx);
        returnStatus = StatusCode::FAILURE;
        return returnStatus;
      }
    }
    auto graphInfo = (*m_graphsInfo)[graphIdx];

    if (graphInfo.numInputTensors != 1) {
      QNN_ERROR("Expecting 1 input tensors, got %d", graphInfo.numInputTensors);
      returnStatus = StatusCode::FAILURE;
      return returnStatus;
    }

    // latents
    if (!writeVaeInput(inputs[0], latents, 1 * 4 * sample_width * sample_height))
      return StatusCode::FAILURE;

    // execute graph
    QNN_DEBUG("Executing vae decoder graph: %d", graphIdx);
    auto start_time = std::chrono::high_resolution_clock::now();

    auto executeStatus = m_qnnFunctionPointers.qnnInterface.graphExecute(
        graphInfo.graph, inputs, graphInfo.numInputTensors, outputs,
        graphInfo.numOutputTensors, m_profileBackendHandle, nullptr);

    auto end_time = std::chrono::high_resolution_clock::now();
    int duration = std::chrono::duration_cast<std::chrono::milliseconds>(
                       end_time - start_time)
                       .count();
    QNN_INFO("vae decoder graph execution time: %d ms", duration);

    if (QNN_GRAPH_NO_ERROR != executeStatus) {
      returnStatus = StatusCode::FAILURE;
      QNN_ERROR("vae decoder graph execution failed!");
    }

    // get output
    if (StatusCode::SUCCESS == returnStatus) {
      if (!readVaeOutput(pixel_values, &outputs[0],
                         (size_t)3 * output_width * output_height)) {
        returnStatus = StatusCode::FAILURE;
        return returnStatus;
      }
    }
    return returnStatus;
  }

  // npuforge `231_masked_v1` SDXL UNet: sample [1,4,H,W], timestamp int32 [1],
  // encoder_hidden_states [1,seq,2048], encoder_attention_mask [1,seq],
  // text_embeds [1,1280], time_ids [1,6] -> output. Bound BY NAME: its input
  // ORDER differs from xororz's graphs (the mask comes first), and the
  // positional binding below would feed the wrong tensors without an error.
  StatusCode executeUnetGraphsSDXLMasked(float *sample, int timestep,
                                         float *encoder_hidden_states,
                                         int seq_len, float *mask,
                                         float *text_embeds, float *time_ids,
                                         float *out_sample) {
    if (!ensureIoTensors()) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];
    const size_t latent_elems = 4 * (size_t)sample_width * sample_height;
    const size_t hid = text_embedding_size + text_embedding_size_2;
    // Dtype-aware (patch 018): Mr.J's graph is float32 IO, npuforge's SDXL Swap
    // template u16-quantized IO with an INT_32 timestamp.
    const float ts_f = static_cast<float>(timestep);
    if (!writeNamedInput(graphInfo, "timestamp", &ts_f, 1) ||
        !writeNamedInput(graphInfo, "sample", sample, latent_elems) ||
        !writeNamedInput(graphInfo, "encoder_hidden_states",
                         encoder_hidden_states, (size_t)seq_len * hid) ||
        !writeNamedInput(graphInfo, "encoder_attention_mask", mask, seq_len) ||
        !writeNamedInput(graphInfo, "text_embeds", text_embeds,
                         text_embedding_size_2) ||
        !writeNamedInput(graphInfo, "time_ids", time_ids, 6))
      return StatusCode::FAILURE;
    // The SDXL Swap template's LoRA / ControlNet / IP-Adapter inputs: bound by
    // name from the request's lora_dir, else zeros (the identity) -- 015's rule.
    if (graphInfo.numInputTensors > 6 && !writeExtraInputs(graphInfo, 0, true))
      return StatusCode::FAILURE;
    if (!runGraph(graphInfo, "sdxl masked unet")) return StatusCode::FAILURE;
    Qnn_Tensor_t *o =
        findTensor(outputs, graphInfo.numOutputTensors, "output");
    if (!o) o = &outputs[0];
    // The float copy had no count check: a smaller output read past its end.
    if (!readTensorFloats(out_sample, o, latent_elems,
                          "sdxl masked unet output")) {
      QNN_ERROR("sdxl masked unet: cannot read output (type 0x%x)",
                (unsigned)QNN_TENSOR_GET_DATA_TYPE(*o));
      return StatusCode::FAILURE;
    }
    return StatusCode::SUCCESS;
  }

  // nightmare (062): npuforge's masked SD 1.5 UNet (`231_masked.patch` applied
  // to a plain export's unet.bin): sample [1,4,H,W], timestamp, text_embedding
  // [1,seq,768] (77-token CLIP chunks, unused ones zero), encoder_attention_mask
  // [1,seq] (1 over a used chunk) -> output. Bound BY NAME like the SDXL one:
  // a mask left at zero masks every chunk and the picture ignores the prompt
  // with no error at all.
  StatusCode executeUnetGraphsMasked(float *sample, int timestep,
                                     float *text_embedding, int seq_len,
                                     float *mask, float *out_sample) {
    if (!ensureIoTensors()) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];
    const size_t latent_elems = 4 * (size_t)sample_width * sample_height;
    const float ts_f = static_cast<float>(timestep);
    if (!writeNamedInput(graphInfo, "timestamp", &ts_f, 1) ||
        !writeNamedInput(graphInfo, "sample", sample, latent_elems) ||
        !writeNamedInput(graphInfo, "text_embedding", text_embedding,
                         (size_t)seq_len * text_embedding_size) ||
        !writeNamedInput(graphInfo, "encoder_attention_mask", mask, seq_len))
      return StatusCode::FAILURE;
    if (graphInfo.numInputTensors > 4 && !writeExtraInputs(graphInfo, 0, true))
      return StatusCode::FAILURE;
    if (!runGraph(graphInfo, "sd15 masked unet")) return StatusCode::FAILURE;
    Qnn_Tensor_t *o =
        findTensor(outputs, graphInfo.numOutputTensors, "output");
    if (!o) o = &outputs[0];
    if (QNN_TENSOR_GET_DATA_TYPE(*o) == QNN_DATATYPE_FLOAT_32 &&
        tensorElems(*o) == latent_elems) {
      memcpy(out_sample, QNN_TENSOR_GET_CLIENT_BUF(*o).data,
             latent_elems * sizeof(float));
    } else if (tensorElems(*o) != latent_elems ||
               qnn::tools::iotensor::StatusCode::SUCCESS !=
                   m_ioTensor.convertToFloatInto(out_sample, o)) {
      QNN_ERROR("sd15 masked unet: cannot read output (type 0x%x)",
                (unsigned)QNN_TENSOR_GET_DATA_TYPE(*o));
      return StatusCode::FAILURE;
    }
    return StatusCode::SUCCESS;
  }

  StatusCode executeUnetGraphsSDXL(float *sample, int timestep,
                                   float *encoder_hidden_states,
                                   float *text_embeds, float *time_ids,
                                   float *out_sample) {
    auto returnStatus = StatusCode::SUCCESS;

    size_t graphIdx = 0;
    QNN_DEBUG("Starting sdxl unet execution for graphIdx: %d", graphIdx);

    if (inputs == nullptr || outputs == nullptr) {
      if (qnn::tools::iotensor::StatusCode::SUCCESS !=
          m_ioTensor.setupInputAndOutputTensors(&inputs, &outputs,
                                                (*m_graphsInfo)[graphIdx])) {
        QNN_ERROR(
            "Error in setting up Input and output Tensors for graphIdx: %d",
            graphIdx);
        returnStatus = StatusCode::FAILURE;
        return returnStatus;
      }
    }
    auto graphInfo = (*m_graphsInfo)[graphIdx];

    if (graphInfo.numInputTensors != 5) {
      QNN_ERROR("Expecting 5 input tensors for sdxl unet, got %d",
                graphInfo.numInputTensors);
      returnStatus = StatusCode::FAILURE;
      return returnStatus;
    }

    // Positional, as always: sample, encoder_hidden_states, timestep,
    // time_ids, text_embeds. Each by its own data type (fp32 on xororz's
    // graphs, UFIXED_16 on a soc 85 export): the float memcpy into a u16
    // buffer overran it by 2x. A float graph gets the same bytes as before.
    const size_t latent_elems = (size_t)4 * sample_width * sample_height;
    // nightmare (041)'s rule, here too: the graph's size must be the request's.
    if (!vaeCountsMatch(inputs[0], latent_elems, "sdxl unet sample") ||
        !vaeCountsMatch(outputs[0], latent_elems, "sdxl unet prediction"))
      return StatusCode::FAILURE;
    // sample (1x4xHxW)
    if (!writeTensorFloats(inputs[0], sample, latent_elems, "sdxl unet sample"))
      return StatusCode::FAILURE;

    // timestep (int32, 1)
    {
      Qnn_Tensor_t &t = inputs[2];
      const Qnn_DataType_t dt = QNN_TENSOR_GET_DATA_TYPE(t);
      if (dt == QNN_DATATYPE_INT_32 || dt == QNN_DATATYPE_UINT_32) {
        // The int write it always was; only the size is checked now.
        if (QNN_TENSOR_GET_CLIENT_BUF(t).data == nullptr ||
            QNN_TENSOR_GET_CLIENT_BUF(t).dataSize < sizeof(int32_t)) {
          QNN_ERROR("sdxl unet timestep: the buffer holds %u bytes, 4 needed",
                    (unsigned)QNN_TENSOR_GET_CLIENT_BUF(t).dataSize);
          return StatusCode::FAILURE;
        }
        static_cast<int32_t *>(QNN_TENSOR_GET_CLIENT_BUF(t).data)[0] = timestep;
      } else {
        const float ts_f = static_cast<float>(timestep);
        if (!writeTensorFloats(t, &ts_f, 1, "sdxl unet timestep"))
          return StatusCode::FAILURE;
      }
    }

    // encoder_hidden_states (1x77x2048)
    if (!writeTensorFloats(
            inputs[1], encoder_hidden_states,
            (size_t)77 * (text_embedding_size + text_embedding_size_2),
            "sdxl unet encoder_hidden_states"))
      return StatusCode::FAILURE;

    // text_embeds (1x1280)
    if (!writeTensorFloats(inputs[4], text_embeds, (size_t)text_embedding_size_2,
                           "sdxl unet text_embeds"))
      return StatusCode::FAILURE;

    // time_ids (1x6)
    if (!writeTensorFloats(inputs[3], time_ids, 6, "sdxl unet time_ids"))
      return StatusCode::FAILURE;

    QNN_DEBUG("Executing sdxl unet graph: %d", graphIdx);
    auto start_time = std::chrono::high_resolution_clock::now();

    auto executeStatus = m_qnnFunctionPointers.qnnInterface.graphExecute(
        graphInfo.graph, inputs, graphInfo.numInputTensors, outputs,
        graphInfo.numOutputTensors, m_profileBackendHandle, nullptr);

    auto end_time = std::chrono::high_resolution_clock::now();
    int duration = std::chrono::duration_cast<std::chrono::milliseconds>(
                       end_time - start_time)
                       .count();
    QNN_INFO("sdxl unet graph execution time: %d ms", duration);

    if (QNN_GRAPH_NO_ERROR != executeStatus) {
      returnStatus = StatusCode::FAILURE;
      QNN_ERROR("sdxl unet graph execution failed!");
      return returnStatus;
    }

    // out_sample (1x4xHxW)
    if (!readTensorFloats(out_sample, &outputs[0], latent_elems,
                          "sdxl unet prediction"))
      return StatusCode::FAILURE;

    return returnStatus;
  }

  StatusCode executeVaeEncoderGraphsSDXL(float *pixel_values, float *mean,
                                         float *std) {
    auto returnStatus = StatusCode::SUCCESS;

    size_t graphIdx = 0;
    QNN_DEBUG("Starting sdxl vae encoder execution for graphIdx: %d", graphIdx);

    if (inputs == nullptr || outputs == nullptr) {
      if (qnn::tools::iotensor::StatusCode::SUCCESS !=
          m_ioTensor.setupInputAndOutputTensors(&inputs, &outputs,
                                                (*m_graphsInfo)[graphIdx])) {
        QNN_ERROR(
            "Error in setting up Input and output Tensors for graphIdx: %d",
            graphIdx);
        returnStatus = StatusCode::FAILURE;
        return returnStatus;
      }
    }
    auto graphInfo = (*m_graphsInfo)[graphIdx];

    if (graphInfo.numInputTensors != 1) {
      QNN_ERROR("Expecting 1 input tensor for sdxl vae encoder, got %d",
                graphInfo.numInputTensors);
      returnStatus = StatusCode::FAILURE;
      return returnStatus;
    }

    if (graphInfo.numOutputTensors < 2) {
      QNN_ERROR("Expecting 2 output tensors for sdxl vae encoder (mean, std), got %d",
                graphInfo.numOutputTensors);
      return StatusCode::FAILURE;
    }

    // pixel_values (1x3xHxW). By the tensor's type, like the SD 1.5 VAE: the
    // float memcpy it was overran a UFIXED_16 input (a soc 85 export) by 2x.
    // nightmare (041): the count check is vaeCountsMatch, inside writeVaeInput.
    if (!writeVaeInput(inputs[0], pixel_values,
                       (size_t)3 * output_width * output_height,
                       "sdxl vae encoder input"))
      return StatusCode::FAILURE;

    QNN_DEBUG("Executing sdxl vae encoder graph: %d", graphIdx);
    auto start_time = std::chrono::high_resolution_clock::now();

    auto executeStatus = m_qnnFunctionPointers.qnnInterface.graphExecute(
        graphInfo.graph, inputs, graphInfo.numInputTensors, outputs,
        graphInfo.numOutputTensors, m_profileBackendHandle, nullptr);

    auto end_time = std::chrono::high_resolution_clock::now();
    int duration = std::chrono::duration_cast<std::chrono::milliseconds>(
                       end_time - start_time)
                       .count();
    QNN_INFO("sdxl vae encoder graph execution time: %d ms", duration);

    if (QNN_GRAPH_NO_ERROR != executeStatus) {
      returnStatus = StatusCode::FAILURE;
      QNN_ERROR("sdxl vae encoder graph execution failed!");
      return returnStatus;
    }

    const size_t lat = (size_t)4 * sample_width * sample_height;
    if (!readVaeOutput(mean, &outputs[0], lat, "sdxl vae encoder mean") ||
        !readVaeOutput(std, &outputs[1], lat, "sdxl vae encoder std"))
      return StatusCode::FAILURE;

    return returnStatus;
  }

  StatusCode executeVaeDecoderGraphsSDXL(float *latents, float *pixel_values) {
    auto returnStatus = StatusCode::SUCCESS;

    size_t graphIdx = 0;
    QNN_DEBUG("Starting sdxl vae decoder execution for graphIdx: %d", graphIdx);

    if (inputs == nullptr || outputs == nullptr) {
      if (qnn::tools::iotensor::StatusCode::SUCCESS !=
          m_ioTensor.setupInputAndOutputTensors(&inputs, &outputs,
                                                (*m_graphsInfo)[graphIdx])) {
        QNN_ERROR(
            "Error in setting up Input and output Tensors for graphIdx: %d",
            graphIdx);
        returnStatus = StatusCode::FAILURE;
        return returnStatus;
      }
    }
    auto graphInfo = (*m_graphsInfo)[graphIdx];

    if (graphInfo.numInputTensors != 1) {
      QNN_ERROR("Expecting 1 input tensor for sdxl vae decoder, got %d",
                graphInfo.numInputTensors);
      returnStatus = StatusCode::FAILURE;
      return returnStatus;
    }

    // latents (1x4xHxW), by the tensor's type (see the encoder).
    if (!writeVaeInput(inputs[0], latents,
                       (size_t)4 * sample_width * sample_height,
                       "sdxl vae decoder input"))
      return StatusCode::FAILURE;

    QNN_DEBUG("Executing sdxl vae decoder graph: %d", graphIdx);
    auto start_time = std::chrono::high_resolution_clock::now();

    auto executeStatus = m_qnnFunctionPointers.qnnInterface.graphExecute(
        graphInfo.graph, inputs, graphInfo.numInputTensors, outputs,
        graphInfo.numOutputTensors, m_profileBackendHandle, nullptr);

    auto end_time = std::chrono::high_resolution_clock::now();
    int duration = std::chrono::duration_cast<std::chrono::milliseconds>(
                       end_time - start_time)
                       .count();
    QNN_INFO("sdxl vae decoder graph execution time: %d ms", duration);

    if (QNN_GRAPH_NO_ERROR != executeStatus) {
      returnStatus = StatusCode::FAILURE;
      QNN_ERROR("sdxl vae decoder graph execution failed!");
      return returnStatus;
    }

    if (!readVaeOutput(pixel_values, &outputs[0],
                       (size_t)3 * output_width * output_height,
                       "sdxl vae decoder output"))
      return StatusCode::FAILURE;

    return returnStatus;
  }

  // ---- shared helpers for the Anima execute paths --------------------------
  bool ensureIoTensors() {
    if (inputs != nullptr && outputs != nullptr) return true;
    if (qnn::tools::iotensor::StatusCode::SUCCESS !=
        m_ioTensor.setupInputAndOutputTensors(&inputs, &outputs,
                                              (*m_graphsInfo)[0])) {
      QNN_ERROR("Error setting up Input/Output tensors");
      return false;
    }
    return true;
  }

  static size_t tensorElems(const Qnn_Tensor_t &t) {
    uint32_t rank = QNN_TENSOR_GET_RANK(t);
    uint32_t *dims = QNN_TENSOR_GET_DIMENSIONS(t);
    size_t n = 1;
    for (uint32_t i = 0; i < rank; ++i) n *= (dims ? dims[i] : 1);
    return n;
  }

  static Qnn_Tensor_t *findTensor(Qnn_Tensor_t *arr, uint32_t count,
                                  const char *name) {
    for (uint32_t i = 0; i < count; ++i) {
      const char *tn = QNN_TENSOR_GET_NAME(arr[i]);
      if (tn && std::strcmp(tn, name) == 0) return &arr[i];
    }
    return nullptr;
  }

  // ---- Extra UNet inputs: the swappable LoRA + ControlNet template ----------
  // A template UNet may declare inputs past the standard three: la_i [din,R] /
  // lb_i [R,dout] / lora_S [T] (rank-R LoRA factors, strength folded into S) and
  // res_0..12 (ControlNet residuals, NHWC). Each is bound BY NAME and zero-filled
  // unless set: zero S and zero residuals are the identity, so the graph renders
  // exactly as its base checkpoint until something is set. Each input is
  // written into its client buffer only when IT changed -- graphExecute never
  // writes an input -- so a LoRA costs one quantization per change, and a
  // ControlNet step rewrites its 13 residuals and nothing else.
  // Values come from setExtraInput(), else <extra dir>/<name>.raw (float32),
  // else zeros; `lora_S` is multiplied by the LoRA strength.
  void setExtraInput(const std::string &name, std::vector<float> data) {
    m_extraInputs[name] = std::move(data);
    m_extraWritten.erase(name);
  }
  // A packed LoRA directory ("" = none) and its strength. Same directory at a
  // new strength rewrites lora_S alone.
  void setLora(const std::string &dir, float strength) {
    if (dir != m_extraDir) {
      m_extraDir = dir;
      m_extraWritten.clear();
    } else if (strength != m_loraStrength) {
      m_extraWritten.erase("lora_S");
    }
    m_loraStrength = strength;
  }
  bool hasInput(const char *name) {
    return ensureIoTensors() &&
           findTensor(inputs, (*m_graphsInfo)[0].numInputTensors, name);
  }
  // nightmare (065): the range the UNet's latent input and, with `output`, its answer can hold, as their tensors
  // show it. False when one of them is float: the graph then goes to 16 bits inside, where nothing shows it.
  bool noiseRange(bool output, start_noise::Range &r) {
    if (!ensureIoTensors()) return false;
    const auto &g = (*m_graphsInfo)[0];
    Qnn_Tensor_t *in = findTensor(inputs, g.numInputTensors, "sample");
    Qnn_Tensor_t *out = findTensor(outputs, g.numOutputTensors, "output");
    if (!in) in = &inputs[0];
    if (!out) out = &outputs[0];
    float lo, hi;
    const bool a = tensorio::encodingRange(ioView(*in), lo, hi);
    if (a) r.meet(lo, hi);
    if (!output) return a;
    const bool b = tensorio::encodingRange(ioView(*out), lo, hi);
    if (b) r.meet(lo, hi);
    return a && b;
  }
  // Element count of a named input, 0 when the graph has none (patch 016).
  size_t inputElems(const char *name) {
    if (!ensureIoTensors()) return 0;
    Qnn_Tensor_t *t =
        findTensor(inputs, (*m_graphsInfo)[0].numInputTensors, name);
    return t ? tensorElems(*t) : 0;
  }

  // The six inputs the SDXL (231 masked) UNet step writes itself (patch 018).
  static bool isSdxlStandardInput(const char *nm) {
    static const char *kStd[] = {"sample", "timestamp", "encoder_hidden_states",
                                 "encoder_attention_mask", "text_embeds",
                                 "time_ids", "text_embedding"};
    for (const char *s : kStd)
      if (std::strcmp(nm, s) == 0) return true;
    return false;
  }

  // `first`: SD1.5 templates put their extras after the standard three; the SDXL
  // Swap template is bound wholly by name, so it passes 0 and skips its six.
  bool writeExtraInputs(const qnn_wrapper_api::GraphInfo_t &graphInfo,
                        uint32_t first = 3, bool skipSdxlStandard = false) {
    int written = 0, from_file = 0, zeroed = 0;
    for (uint32_t i = first; i < graphInfo.numInputTensors; ++i) {
      const char *nm = QNN_TENSOR_GET_NAME(inputs[i]);
      if (skipSdxlStandard && isSdxlStandardInput(nm)) continue;
      if (m_extraWritten.count(nm)) continue;
      const size_t n = tensorElems(inputs[i]);
      std::vector<float> buf;
      auto it = m_extraInputs.find(nm);
      if (it != m_extraInputs.end()) {
        buf = it->second;
      } else if (!m_extraDir.empty()) {
        std::ifstream f(m_extraDir + "/" + nm + ".raw", std::ios::binary);
        if (f) {
          buf.resize(n);
          f.read(reinterpret_cast<char *>(buf.data()), n * sizeof(float));
          if (static_cast<size_t>(f.gcount()) != n * sizeof(float)) {
            QNN_ERROR("extra input '%s': file holds %zu bytes, graph wants %zu",
                      nm, static_cast<size_t>(f.gcount()), n * sizeof(float));
            return false;
          }
          ++from_file;
        }
      }
      if (buf.empty()) {
        buf.assign(n, 0.0f);
        ++zeroed;
      }
      if (buf.size() != n) {
        QNN_ERROR("extra input '%s': %zu values, graph wants %zu", nm,
                  buf.size(), n);
        return false;
      }
      if (std::strcmp(nm, "lora_S") == 0)
        for (auto &v : buf) v *= m_loraStrength;
      if (!writeNamedQuantU16(graphInfo, nm, buf.data())) return false;
      m_extraWritten.insert(nm);
      ++written;
    }
    if (written > 13)  // not the per-step residual refresh
      QNN_INFO("extra unet inputs: %d written (%d from %s, %d zero)", written,
               from_file, m_extraDir.empty() ? "-" : m_extraDir.c_str(),
               zeroed);
    return true;
  }

  // ⚠⚠ DTYPE-AWARE input write, by name (patch 018). Mr.J's SDXL UNet (npuforge's
  // plain SDXL) declares float32 IO; npuforge's SDXL SWAP template declares every
  // input UFIXED_POINT_16 (and `timestamp` INT_32) -- memcpy of float32 into its
  // u16 client buffer overruns it by 2x. Float32 is copied, INT_32 cast, u16
  // quantized through the tensor's own encoding.
  bool writeNamedInput(const qnn_wrapper_api::GraphInfo_t &graphInfo,
                       const char *name, const float *src, size_t elems) {
    Qnn_Tensor_t *t = findTensor(inputs, graphInfo.numInputTensors, name);
    if (!t) {
      QNN_ERROR("missing input tensor '%s'", name);
      return false;
    }
    if (tensorElems(*t) != elems) {
      QNN_ERROR("input '%s': %zu values, graph wants %zu", name, elems,
                tensorElems(*t));
      return false;
    }
    // FLOAT_32 copied, INT_32 cast, UFIXED_16 (and now UFIXED_8) quantized,
    // the buffer's byte size checked first; anything else refused.
    return writeTensorFloats(*t, src, elems, name);
  }

  bool writeNamedFloat(const qnn_wrapper_api::GraphInfo_t &graphInfo,
                       const char *name, const float *src, size_t elems) {
    Qnn_Tensor_t *t = findTensor(inputs, graphInfo.numInputTensors, name);
    if (!t) {
      QNN_ERROR("anima: missing input tensor '%s'", name);
      return false;
    }
    memcpy(QNN_TENSOR_GET_CLIENT_BUF(*t).data, src, elems * sizeof(float));
    return true;
  }

  bool runGraph(const qnn_wrapper_api::GraphInfo_t &graphInfo,
                const char *tag) {
    auto start = std::chrono::high_resolution_clock::now();
    auto st = m_qnnFunctionPointers.qnnInterface.graphExecute(
        graphInfo.graph, inputs, graphInfo.numInputTensors, outputs,
        graphInfo.numOutputTensors, m_profileBackendHandle, nullptr);
    auto end = std::chrono::high_resolution_clock::now();
    QNN_INFO(
        "%s graph execution time: %d ms", tag,
        (int)std::chrono::duration_cast<std::chrono::milliseconds>(end - start)
            .count());
    if (QNN_GRAPH_NO_ERROR != st) {
      QNN_ERROR("%s graph execution failed!", tag);
      return false;
    }
    return true;
  }

  // One-time dump of a graph's IO names+sizes, so the on-device tensor naming
  // can be verified against export_onnx_anima.py's input/output_names.
  void logAnimaIoOnce(const char *tag,
                      const qnn_wrapper_api::GraphInfo_t &graphInfo) {
    if (anima_io_logged_) return;
    anima_io_logged_ = true;
    for (uint32_t i = 0; i < graphInfo.numInputTensors; ++i)
      QNN_INFO("[anima %s] in[%u] name=%s elems=%zu", tag, i,
               QNN_TENSOR_GET_NAME(inputs[i]), tensorElems(inputs[i]));
    for (uint32_t i = 0; i < graphInfo.numOutputTensors; ++i)
      QNN_INFO("[anima %s] out[%u] name=%s elems=%zu", tag, i,
               QNN_TENSOR_GET_NAME(outputs[i]), tensorElems(outputs[i]));
  }

  // ---- Anima (split DiT + 16-ch Wan VAE) -----------------------------------
  // Anima graphs are converted with --preserve_io_datatype, so every IO tensor
  // is fp32 (direct memcpy, by count, with no type check). The split DiT crosses only TWO
  // named intermediates between part-1 and part-2 (hidden, emb); part-2
  // recomputes adaln + rope internally from `timestamp` (and the static grid),
  // and the app re-supplies `context`. Passing adaln/rope as flat graph inputs
  // used to force part-2's residual stream into a slow layout (~+200M
  // cycles/block); computing them inside removes it. We bind every tensor by
  // its (ONNX) name. Matches export_onnx_anima_scaled.py PART1_OUT_NAMES.
  static constexpr const char *kAnimaPart1OutNames[2] = {"hidden", "emb"};

  // part-1: (sample, timestamp, encoder_hidden_states) -> (hidden, emb).
  StatusCode executeAnimaUnetPart1(float *sample, float timestep,
                                   float *context,
                                   std::vector<std::vector<float>> &out2) {
    if (!ensureIoTensors()) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];
    logAnimaIoOnce("unet_part1", graphInfo);

    const int latent_elems =
        1 * anima_latent_channels * sample_width * sample_height;
    const int ctx_elems = 1 * anima_text_seq_len * anima_text_embedding_size;
    if (!writeNamedFloat(graphInfo, "sample", sample, latent_elems) ||
        !writeNamedFloat(graphInfo, "timestamp", &timestep, 1) ||
        !writeNamedFloat(graphInfo, "encoder_hidden_states", context,
                         ctx_elems))
      return StatusCode::FAILURE;

    if (!runGraph(graphInfo, "anima unet part1")) return StatusCode::FAILURE;

    out2.resize(2);
    for (int k = 0; k < 2; ++k) {
      Qnn_Tensor_t *t = findTensor(outputs, graphInfo.numOutputTensors,
                                   kAnimaPart1OutNames[k]);
      if (!t) {
        QNN_ERROR("anima part1: missing output '%s'", kAnimaPart1OutNames[k]);
        return StatusCode::FAILURE;
      }
      size_t n = tensorElems(*t);
      out2[k].resize(n);
      memcpy(out2[k].data(), QNN_TENSOR_GET_CLIENT_BUF(*t).data,
             n * sizeof(float));
    }
    return StatusCode::SUCCESS;
  }

  // part-2: (hidden, emb) + timestamp + context -> out_sample (1x16xHxW).
  // adaln + rope are recomputed inside the graph from `timestamp`/grid.
  StatusCode executeAnimaUnetPart2(const std::vector<std::vector<float>> &in2,
                                   float timestep, float *context,
                                   float *out_sample) {
    if (!ensureIoTensors()) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];
    logAnimaIoOnce("unet_part2", graphInfo);

    const int ctx_elems = 1 * anima_text_seq_len * anima_text_embedding_size;
    if (!writeNamedFloat(graphInfo, "hidden", in2[0].data(),
                         (int)in2[0].size()) ||
        !writeNamedFloat(graphInfo, "emb", in2[1].data(), (int)in2[1].size()) ||
        !writeNamedFloat(graphInfo, "timestamp", &timestep, 1) ||
        !writeNamedFloat(graphInfo, "context", context, ctx_elems))
      return StatusCode::FAILURE;

    if (!runGraph(graphInfo, "anima unet part2")) return StatusCode::FAILURE;

    const int latent_elems =
        1 * anima_latent_channels * sample_width * sample_height;
    memcpy(out_sample,
           static_cast<float *>(QNN_TENSOR_GET_CLIENT_BUF(outputs[0]).data),
           latent_elems * sizeof(float));
    return StatusCode::SUCCESS;
  }

  // 16-ch latent -> 3-ch pixels. Same shape contract as the SDXL decoder but
  // with 16 input channels.
  StatusCode executeAnimaVaeDecoder(float *latents, float *pixel_values) {
    if (!ensureIoTensors()) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];
    logAnimaIoOnce("vae_decoder", graphInfo);

    const int latent_elems =
        1 * anima_latent_channels * sample_width * sample_height;
    memcpy(static_cast<float *>(QNN_TENSOR_GET_CLIENT_BUF(inputs[0]).data),
           latents, latent_elems * sizeof(float));

    if (!runGraph(graphInfo, "anima vae decoder")) return StatusCode::FAILURE;

    const int pixel_elems = 1 * 3 * output_width * output_height;
    memcpy(pixel_values,
           static_cast<float *>(QNN_TENSOR_GET_CLIENT_BUF(outputs[0]).data),
           pixel_elems * sizeof(float));
    return StatusCode::SUCCESS;
  }

  // 3-ch pixels (1x3xHxW, -1..1) -> 16-ch latent distribution (mean, std).
  // Same single-input / two-output contract as the SDXL VAE encoder, but with
  // 16 latent channels. Used for Anima img2img / inpaint / aspect-pad.
  StatusCode executeAnimaVaeEncoder(float *pixel_values, float *mean,
                                    float *std_dev) {
    if (!ensureIoTensors()) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];
    logAnimaIoOnce("vae_encoder", graphInfo);

    const int pixel_elems = 1 * 3 * output_width * output_height;
    memcpy(static_cast<float *>(QNN_TENSOR_GET_CLIENT_BUF(inputs[0]).data),
           pixel_values, pixel_elems * sizeof(float));

    if (!runGraph(graphInfo, "anima vae encoder")) return StatusCode::FAILURE;

    const int latent_elems =
        1 * anima_latent_channels * sample_width * sample_height;
    memcpy(mean,
           static_cast<float *>(QNN_TENSOR_GET_CLIENT_BUF(outputs[0]).data),
           latent_elems * sizeof(float));
    memcpy(std_dev,
           static_cast<float *>(QNN_TENSOR_GET_CLIENT_BUF(outputs[1]).data),
           latent_elems * sizeof(float));
    return StatusCode::SUCCESS;
  }

  // Merged Qwen3 + LLM-adapter text encoder. Inputs: input_embedding
  // [1,QWEN_SEQ,1024] fp32, t5_ids [1,T5_SEQ] int32, t5_mask [1,T5_SEQ] fp32,
  // qwen_mask [1,QWEN_SEQ] fp32. Output: context [1,T5_SEQ,1024] fp32. (t5_ids
  // is declared int32 in the graph thanks to --preserve_io_datatype, and the
  // C++ QNN API takes a real int32 buffer: unlike qnn-net-run which wants
  // float32 raw.)
  StatusCode executeAnimaClip(const float *input_embedding,
                              const int32_t *t5_ids, const float *t5_mask,
                              const float *qwen_mask, float *out_context) {
    if (!ensureIoTensors()) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];
    logAnimaIoOnce("clip", graphInfo);

    const int QS = anima_qwen_seq_len;
    const int TS = anima_text_seq_len;
    const int D = anima_text_embedding_size;
    if (!writeNamedFloat(graphInfo, "input_embedding", input_embedding,
                         (size_t)QS * D) ||
        !writeNamedFloat(graphInfo, "t5_mask", t5_mask, TS) ||
        !writeNamedFloat(graphInfo, "qwen_mask", qwen_mask, QS))
      return StatusCode::FAILURE;
    // t5_ids is int32 (not float): bind it directly.
    Qnn_Tensor_t *ti = findTensor(inputs, graphInfo.numInputTensors, "t5_ids");
    if (!ti) {
      QNN_ERROR("anima clip: missing input 't5_ids'");
      return StatusCode::FAILURE;
    }
    memcpy(QNN_TENSOR_GET_CLIENT_BUF(*ti).data, t5_ids,
           (size_t)TS * sizeof(int32_t));

    if (!runGraph(graphInfo, "anima clip")) return StatusCode::FAILURE;

    Qnn_Tensor_t *to =
        findTensor(outputs, graphInfo.numOutputTensors, "context");
    if (!to) {
      QNN_ERROR("anima clip: missing output 'context'");
      return StatusCode::FAILURE;
    }
    memcpy(out_context, QNN_TENSOR_GET_CLIENT_BUF(*to).data,
           (size_t)TS * D * sizeof(float));
    return StatusCode::SUCCESS;
  }

  // ---- ControlNet (Qualcomm AI Hub canny bundle) ---------------------------
  // All IO tensors are NHWC uint16 (UFIXED_POINT_16); every input is written
  // through its own embedded quant params and every output dequantized the
  // same way, so the float roundtrip absorbs the controlnet-output vs
  // unet-input scale differences. Tensors are bound by name (the bundle's
  // graph input order is not guaranteed to match the app's call order).
  bool writeNamedQuantU16(const qnn_wrapper_api::GraphInfo_t &graphInfo,
                          const char *name, const float *src) {
    Qnn_Tensor_t *t = findTensor(inputs, graphInfo.numInputTensors, name);
    if (!t) {
      QNN_ERROR("controlnet: missing input tensor '%s'", name);
      return false;
    }
    // ⚠⚠ DTYPE-AWARE, and it must be. The AI Hub bundle declares `timestep` as
    // a QUANTIZED u16 (scale 1.5244e-2); a graph exported by our own pipeline
    // declares it INT_32 and unquantized, exactly like sd15npu's `timestamp`.
    // Quantizing a float into an int32 tensor with undefined quant params
    // writes garbage -- and a UNet fed a garbage timestep denoises BLIND,
    // producing structure-free mush inside the mask while everything outside is
    // restored by the latent blend and still looks perfect. That is a
    // singularly misleading symptom: it looks like a bad model, not a bad
    // integer. Cost one device session (2026-08-17).
    // INT_32 cast, UFIXED_16 quantized, as before. Every other type was
    // written as u16 too: a FLOAT_32 input got half a buffer of u16 codes and a
    // UFIXED_8 one was overrun 2x. Now by the tensor's type (TensorIo.hpp),
    // anything it cannot convert refused. The caller holds tensorElems values.
    return writeTensorFloats(*t, src, tensorElems(*t), name);
  }

  bool readNamedFloat(const qnn_wrapper_api::GraphInfo_t &graphInfo,
                      const char *name, std::vector<float> &dst) {
    Qnn_Tensor_t *t = findTensor(outputs, graphInfo.numOutputTensors, name);
    if (!t) {
      QNN_ERROR("controlnet: missing output tensor '%s'", name);
      return false;
    }
    dst.resize(tensorElems(*t));
    return qnn::tools::iotensor::StatusCode::SUCCESS ==
           m_ioTensor.convertToFloatInto(dst.data(), t);
  }

  // controlnet.bin: (latent[1,64,64,4], timestep[1,1], text_emb[1,77,768],
  // image_cond[1,512,512,3] canny 0..1) -> 13 residuals
  // (down_block_0..11, mid_block), dequantized to float in out13.
  StatusCode executeControlnetGraphs(const float *latent_nhwc, float timestep,
                                     const float *text_emb,
                                     const float *image_cond,
                                     std::vector<std::vector<float>> &out13) {
    if (!ensureIoTensors()) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];

    if (!writeNamedQuantU16(graphInfo, "latent", latent_nhwc) ||
        !writeNamedQuantU16(graphInfo, "timestep", &timestep) ||
        !writeNamedQuantU16(graphInfo, "text_emb", text_emb) ||
        !writeNamedQuantU16(graphInfo, "image_cond", image_cond))
      return StatusCode::FAILURE;

    if (!runGraph(graphInfo, "controlnet")) return StatusCode::FAILURE;

    out13.resize(13);
    for (int i = 0; i < 12; ++i) {
      std::string nm = "down_block_" + std::to_string(i);
      if (!readNamedFloat(graphInfo, nm.c_str(), out13[i]))
        return StatusCode::FAILURE;
    }
    if (!readNamedFloat(graphInfo, "mid_block", out13[12]))
      return StatusCode::FAILURE;
    return StatusCode::SUCCESS;
  }

  // SDXL ControlNet (backend-patches 023; npuforge docs/SDXL-SWAP-TEMPLATE.md
  // §7b), bound BY NAME through the dtype-aware writeNamedInput (018):
  // sample [1,4,128,128] NCHW, timestep [1] float, encoder_hidden_states
  // [1,77,2048] (the FIRST chunk -- diffusers' SDXL ControlNet has no text
  // mask), text_embeds [1,1280], time_ids [1,6], controlnet_cond
  // [1,3,1024,1024] NCHW in [0,1] -> res_0..9 NHWC at conditioning scale 1,
  // exactly the SDXL Swap UNet's residual inputs.
  StatusCode executeSdxlControlnet(const float *sample, float timestep,
                                   const float *ehs77, const float *text_embeds,
                                   const float *time_ids,
                                   const float *cond_nchw,
                                   std::vector<std::vector<float>> &out10) {
    if (!ensureIoTensors()) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];
    if (!writeNamedInput(graphInfo, "sample", sample, 4 * 128 * 128) ||
        !writeNamedInput(graphInfo, "timestep", &timestep, 1) ||
        !writeNamedInput(graphInfo, "encoder_hidden_states", ehs77,
                         77 * 2048) ||
        !writeNamedInput(graphInfo, "text_embeds", text_embeds, 1280) ||
        !writeNamedInput(graphInfo, "time_ids", time_ids, 6) ||
        !writeNamedInput(graphInfo, "controlnet_cond", cond_nchw,
                         3 * 1024 * 1024))
      return StatusCode::FAILURE;
    if (!runGraph(graphInfo, "controlnet")) return StatusCode::FAILURE;
    out10.resize(10);
    for (int i = 0; i < 10; ++i) {
      const std::string nm = "res_" + std::to_string(i);
      if (!readNamedFloat(graphInfo, nm.c_str(), out10[i]))
        return StatusCode::FAILURE;
    }
    return StatusCode::SUCCESS;
  }

  // Size the 13 residual buffers from the UNET graph itself and zero them.
  //
  // Adding zero at a skip connection is the identity, so a zero-filled residual
  // set is EXACTLY "no ControlNet" -- which is how one 16-input graph serves
  // both pose-guided and plain inpainting from a single download, and skips the
  // ControlNet pass entirely when no hint was given.
  //
  // Sized from the graph rather than hardcoded: the shapes differ per
  // resolution, and a wrong constant here would be a silent buffer overrun in
  // writeNamedQuantU16, which copies tensorElems floats from the caller.
  bool zeroControlResiduals(std::vector<std::vector<float>> &res13) {
    if (!ensureIoTensors()) return false;
    auto graphInfo = (*m_graphsInfo)[0];
    res13.resize(13);
    for (int i = 0; i < 13; ++i) {
      const std::string nm = (i < 12)
                                 ? ("controlnet_downblock" + std::to_string(i))
                                 : std::string("controlnet_midblock");
      Qnn_Tensor_t *t =
          findTensor(inputs, graphInfo.numInputTensors, nm.c_str());
      if (!t) {
        QNN_ERROR("control unet: missing input tensor '%s'", nm.c_str());
        return false;
      }
      res13[i].assign(tensorElems(*t), 0.0f);
    }
    return true;
  }

  // unet.bin (16 inputs): latent/timestep/text_emb + the 13 controlnet
  // residuals (controlnet_downblock0..11, controlnet_midblock) ->
  // output_latent[1,64,64,4].
  //
  // `write_residuals == false` reuses whatever the 13 residual inputs already
  // hold. The client buffers are allocated once by ensureIoTensors() and freed
  // only in ~QnnModel, and graphExecute never writes to an input -- so a
  // residual set that does not change between calls needs quantizing into them
  // ONCE, not on every call. That is worth ~13.4 MB of quantization per UNet
  // call, twice per step, and the caller that benefits is the no-hint path
  // (zero residuals, constant for the whole request).
  // ⚠ Only the CALLER knows whether they changed. Default true = old
  // behaviour.
  StatusCode executeControlUnetGraphs(
      const float *latent_nhwc, float timestep, const float *text_emb,
      const std::vector<std::vector<float>> &res13, float *out_latent_nhwc,
      bool write_residuals = true) {
    if (!ensureIoTensors()) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];

    if (!writeNamedQuantU16(graphInfo, "latent", latent_nhwc) ||
        !writeNamedQuantU16(graphInfo, "timestep", &timestep) ||
        !writeNamedQuantU16(graphInfo, "text_emb", text_emb))
      return StatusCode::FAILURE;
    if (write_residuals) {
      for (int i = 0; i < 12; ++i) {
        std::string nm = "controlnet_downblock" + std::to_string(i);
        if (!writeNamedQuantU16(graphInfo, nm.c_str(), res13[i].data()))
          return StatusCode::FAILURE;
      }
      if (!writeNamedQuantU16(graphInfo, "controlnet_midblock",
                              res13[12].data()))
        return StatusCode::FAILURE;
    }

    if (!runGraph(graphInfo, "controlnet unet")) return StatusCode::FAILURE;

    Qnn_Tensor_t *t =
        findTensor(outputs, graphInfo.numOutputTensors, "output_latent");
    if (!t) {
      QNN_ERROR("controlnet unet: missing output 'output_latent'");
      return StatusCode::FAILURE;
    }
    if (qnn::tools::iotensor::StatusCode::SUCCESS !=
        m_ioTensor.convertToFloatInto(out_latent_nhwc, t))
      return StatusCode::FAILURE;
    return StatusCode::SUCCESS;
  }

  // vae.bin: latent[1,64,64,4] (model space -- the graph divides by 0.18215
  // internally) -> image[1,512,512,3] in 0..1.
  StatusCode executeControlVaeDecoder(const float *latent_nhwc,
                                      float *image_nhwc) {
    if (!ensureIoTensors()) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];

    if (!writeNamedQuantU16(graphInfo, "latent", latent_nhwc))
      return StatusCode::FAILURE;
    if (!runGraph(graphInfo, "controlnet vae")) return StatusCode::FAILURE;

    Qnn_Tensor_t *t = findTensor(outputs, graphInfo.numOutputTensors, "image");
    if (!t) {
      QNN_ERROR("controlnet vae: missing output 'image'");
      return StatusCode::FAILURE;
    }
    if (qnn::tools::iotensor::StatusCode::SUCCESS !=
        m_ioTensor.convertToFloatInto(image_nhwc, t))
      return StatusCode::FAILURE;
    return StatusCode::SUCCESS;
  }

  // nightmare (native review 3): one tensor of an upscaler file, as
  // UpscalerFit.hpp reads it.
  static upscaler_fit::Tensor upscalerTensor(const Qnn_Tensor_t &t) {
    upscaler_fit::Tensor out;
    switch (QNN_TENSOR_GET_DATA_TYPE(t)) {
    case QNN_DATATYPE_FLOAT_32:
      out.float32 = true;
      out.type = "float";
      break;
    case QNN_DATATYPE_FLOAT_16:
      out.type = "16-bit float";
      break;
    case QNN_DATATYPE_UFIXED_POINT_8:
    case QNN_DATATYPE_SFIXED_POINT_8:
    case QNN_DATATYPE_UINT_8:
    case QNN_DATATYPE_INT_8:
      out.type = "8-bit";
      break;
    case QNN_DATATYPE_UFIXED_POINT_16:
    case QNN_DATATYPE_SFIXED_POINT_16:
    case QNN_DATATYPE_UINT_16:
    case QNN_DATATYPE_INT_16:
      out.type = "16-bit";
      break;
    default:
      break;
    }
    const uint32_t rank = QNN_TENSOR_GET_RANK(t);
    const uint32_t *dims = QNN_TENSOR_GET_DIMENSIONS(t);
    for (uint32_t i = 0; dims && i < rank; ++i) out.dims.push_back(dims[i]);
    return out;
  }

  // One 192x192 tile in, one 768x768 tile out, as floats. ⚠ A file that holds
  // anything else is refused before anything is copied or run (native review
  // 3): `why`, when given, gets the sentence for the person.
  StatusCode executeUpscalerGraphs(float *input_image, float *output_image,
                                   std::string *why = nullptr) {
    auto returnStatus = StatusCode::SUCCESS;

    size_t graphIdx = 0;
    QNN_DEBUG("Starting upscaler execution for graphIdx: %d", graphIdx);
    auto graphInfo = (*m_graphsInfo)[graphIdx];

    // nightmare (native review 3): the two copies below are one 192 px tile of
    // floats in and one 768 px tile out whatever the file holds. An imported
    // upscaler of another tile, factor or number type was run all the same:
    // the engine crashed, or the picture was noise. ⚠ Read from the file's own
    // list of tensors, before their buffers are made: the SDK's setup below
    // knows no 16-bit float and no signed fixed point, so a file with one
    // would stop there with no reason given.
    {
      std::vector<upscaler_fit::Tensor> ins, outs;
      for (uint32_t i = 0; i < graphInfo.numInputTensors; ++i)
        ins.push_back(upscalerTensor(graphInfo.inputTensors[i]));
      for (uint32_t i = 0; i < graphInfo.numOutputTensors; ++i)
        outs.push_back(upscalerTensor(graphInfo.outputTensors[i]));
      const std::string misfit = upscaler_fit::misfit(ins, outs);
      if (!misfit.empty()) {
        QNN_ERROR("%s", misfit.c_str());
        if (why) *why = misfit;
        return StatusCode::FAILURE;
      }
    }

    // set input/output tensor
    if (inputs == nullptr || outputs == nullptr) {
      if (qnn::tools::iotensor::StatusCode::SUCCESS !=
          m_ioTensor.setupInputAndOutputTensors(&inputs, &outputs,
                                                (*m_graphsInfo)[graphIdx])) {
        QNN_ERROR(
            "Error in setting up Input and output Tensors for graphIdx: %d",
            graphIdx);
        returnStatus = StatusCode::FAILURE;
        return returnStatus;
      }
    }

    // input_image (quantized to uint8, 1x3x192x192)
    {
      // uint8_t *input_uint8 =
      //     static_cast<uint8_t *>(QNN_TENSOR_GET_CLIENT_BUF(inputs[0]).data);
      // int elementCount = 1 * 3 * 192 * 192;
      // qnn::tools::datautil::floatToTfN(
      //     input_uint8, input_image,
      //     inputs[0].v1.quantizeParams.scaleOffsetEncoding.offset,
      //     inputs[0].v1.quantizeParams.scaleOffsetEncoding.scale,
      //     elementCount);
      memcpy(static_cast<float *>(QNN_TENSOR_GET_CLIENT_BUF(inputs[0]).data),
             input_image, upscaler_fit::kInputFloats * sizeof(float));
    }

    // execute graph
    QNN_DEBUG("Executing upscaler graph: %d", graphIdx);
    auto start_time = std::chrono::high_resolution_clock::now();

    auto executeStatus = m_qnnFunctionPointers.qnnInterface.graphExecute(
        graphInfo.graph, inputs, graphInfo.numInputTensors, outputs,
        graphInfo.numOutputTensors, m_profileBackendHandle, nullptr);

    auto end_time = std::chrono::high_resolution_clock::now();
    int duration = std::chrono::duration_cast<std::chrono::milliseconds>(
                       end_time - start_time)
                       .count();
    QNN_INFO("upscaler graph execution time: %d ms", duration);

    if (QNN_GRAPH_NO_ERROR != executeStatus) {
      returnStatus = StatusCode::FAILURE;
      QNN_ERROR("upscaler graph execution failed!");
    }

    // get output
    // if (StatusCode::SUCCESS == returnStatus) {
    //   float *tmp = nullptr;
    //   int elementCount = 1 * 3 * 768 * 768;
    //   if (qnn::tools::iotensor::StatusCode::SUCCESS !=
    //       m_ioTensor.convertToFloat(&tmp, &outputs[0])) {
    //     returnStatus = StatusCode::FAILURE;
    //     return returnStatus;
    //   }
    //   memcpy(output_image, tmp, elementCount * sizeof(float));
    //   free(tmp);
    // }
    memcpy(output_image,
           static_cast<float *>(QNN_TENSOR_GET_CLIENT_BUF(outputs[0]).data),
           upscaler_fit::kOutputFloats * sizeof(float));
    return returnStatus;
  }

  StatusCode createFromBuffer(const uint8_t *buffer, uint64_t bufferSize) {
    if (nullptr == buffer || 0 == bufferSize) {
      QNN_ERROR("Invalid buffer provided. Buffer is null or size is 0.");
      return StatusCode::FAILURE;
    }

    if (nullptr ==
            m_qnnFunctionPointers.qnnSystemInterface.systemContextCreate ||
        nullptr == m_qnnFunctionPointers.qnnSystemInterface
                       .systemContextGetBinaryInfo ||
        nullptr == m_qnnFunctionPointers.qnnSystemInterface.systemContextFree) {
      QNN_ERROR("QNN System function pointers are not populated.");
      return StatusCode::FAILURE;
    }

    auto returnStatus = StatusCode::SUCCESS;
    QnnSystemContext_Handle_t sysCtxHandle{nullptr};

    if (QNN_SUCCESS !=
        m_qnnFunctionPointers.qnnSystemInterface.systemContextCreate(
            &sysCtxHandle)) {
      QNN_ERROR("Could not create system handle.");
      returnStatus = StatusCode::FAILURE;
    }

    const QnnSystemContext_BinaryInfo_t *binaryInfo{nullptr};
    Qnn_ContextBinarySize_t binaryInfoSize{0};

    void *nonConstBuffer =
        const_cast<void *>(static_cast<const void *>(buffer));

    if (StatusCode::SUCCESS == returnStatus &&
        QNN_SUCCESS !=
            m_qnnFunctionPointers.qnnSystemInterface.systemContextGetBinaryInfo(
                sysCtxHandle, nonConstBuffer, bufferSize, &binaryInfo,
                &binaryInfoSize)) {
      QNN_ERROR("Failed to get context binary info");
      returnStatus = StatusCode::FAILURE;
    }

    if (StatusCode::SUCCESS == returnStatus &&
        !copyMetadataToGraphsInfo(binaryInfo, m_graphsInfo, m_graphsCount)) {
      QNN_ERROR("Failed to copy metadata.");
      returnStatus = StatusCode::FAILURE;
    }

    m_qnnFunctionPointers.qnnSystemInterface.systemContextFree(sysCtxHandle);
    sysCtxHandle = nullptr;

    if (StatusCode::SUCCESS == returnStatus &&
        nullptr == m_qnnFunctionPointers.qnnInterface.contextCreateFromBinary) {
      QNN_ERROR("contextCreateFromBinaryFnHandle is nullptr.");
      returnStatus = StatusCode::FAILURE;
    }

    if (StatusCode::SUCCESS == returnStatus &&
        m_qnnFunctionPointers.qnnInterface.contextCreateFromBinary(
            m_backendHandle, m_deviceHandle,
            (const QnnContext_Config_t **)m_contextConfig, nonConstBuffer,
            bufferSize, &m_context, m_profileBackendHandle)) {
      QNN_ERROR("Could not create context from binary.");
      returnStatus = StatusCode::FAILURE;
    }

    if (ProfilingLevel::OFF != m_profilingLevel) {
      extractBackendProfilingInfo(m_profileBackendHandle, nullptr);
    }

    m_isContextCreated = true;

    if (StatusCode::SUCCESS == returnStatus) {
      for (size_t graphIdx = 0; graphIdx < m_graphsCount; graphIdx++) {
        if (nullptr == m_qnnFunctionPointers.qnnInterface.graphRetrieve) {
          QNN_ERROR("graphRetrieveFnHandle is nullptr.");
          returnStatus = StatusCode::FAILURE;
          break;
        }
        if (QNN_SUCCESS != m_qnnFunctionPointers.qnnInterface.graphRetrieve(
                               m_context, (*m_graphsInfo)[graphIdx].graphName,
                               &((*m_graphsInfo)[graphIdx].graph))) {
          QNN_ERROR("Unable to retrieve graph handle for graph Idx: %d",
                    graphIdx);
          returnStatus = StatusCode::FAILURE;
        }
      }
    }

    if (StatusCode::SUCCESS != returnStatus) {
      QNN_DEBUG("Cleaning up graph Info structures.");
      qnn_wrapper_api::freeGraphsInfo(&m_graphsInfo, m_graphsCount);
    }

    return returnStatus;
  }

 private:
  std::map<std::string, std::vector<float>> m_extraInputs;
  std::string m_extraDir;
  float m_loraStrength = 1.0f;
  std::set<std::string> m_extraWritten;

  // Backing storage for the spill-fill group-registration context config.
  // These must outlive the contextCreateFromBinary call, so they live as
  // members rather than locals in setSpillFillGroup().
  QnnHtpContext_CustomConfig_t m_sfHtpConfig{};
  QnnContext_Config_t m_sfCtxConfig{};
  QnnContext_Config_t *m_sfCtxConfigPtrs[2] = {nullptr, nullptr};
};

#endif  // QNNMODEL_HPP