add_executable(gpu_check gpu_check.cc)
target_include_directories(gpu_check PUBLIC $<BUILD_INTERFACE:${ML_DRIFT_PARENT_DIR}>)
target_link_libraries(gpu_check
  PUBLIC
    absl::status
    absl::statusor
    absl::strings
    mld_cl_cl_command_queue
    mld_cl_cl_event
    mld_cl_environment
    mld_cl_inference_context
    mld_cl_opencl_wrapper
    mld_cl_tensor
    mld_common_data_type
    mld_common_gpu_info
    mld_common_gpu_model
    mld_common_gpu_model_builder
    mld_common_model_hints
    mld_common_operations
    mld_common_precision
    mld_common_shape
    mld_common_task_gpu_operation
    mld_common_task_quant_params_conversion
    mld_common_task_tensor_desc
    mld_common_task_weights_conversion
    mld_common_task_weights_layout
    mld_common_tensor
)
