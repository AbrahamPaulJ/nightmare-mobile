#ifndef VIDEOENDPOINT_HPP
#define VIDEOENDPOINT_HPP

#include <atomic>
#include <chrono>
#include <cstdio>
#include <fstream>
#include <thread>
#include <memory>
#include <mutex>
#include <random>
#include <string>
#include <vector>

#include "PipelineDit.hpp"
#include "SDUtils.hpp"
#include "httplib.h"
#include "json.hpp"

// nightmare (backend 028): text/image to video for Wan 2.2 TI2V. Progress
// arrives as /generate's SSE events; the frames go to the file named by "out"
// (raw RGB, written as they are decoded) rather than through the socket:
// 121 frames at 832x480 are 145 MB. Layout: "NMV1", then int32 little-endian
// width, height, frame count, fps, then each frame's RGB8 bytes in order.
// nightmare (051): a render waits between steps while this is set, for the app's battery-heat pause. POST /pause
// {"paused": true|false} sets it; the step callback below sleeps on it and sends a "paused" progress event every
// few seconds, so the client's read timeout never fires on a long wait. A client gone ends the wait (and the render).
static std::atomic<bool> g_video_paused{false};

static void registerVideoEndpoint(httplib::Server &svr, PipelineDit *pipeline,
                                  std::mutex &generation_mutex) {
  svr.Post("/pause", [](const httplib::Request &request, httplib::Response &res) {
    try {
      const auto json = nlohmann::json::parse(request.body);
      g_video_paused.store(json.value("paused", false));
      res.set_content(nlohmann::json{{"paused", g_video_paused.load()}}.dump(), "application/json");
    } catch (const std::exception &e) {
      res.status = 400;
      res.set_content(nlohmann::json{{"error", e.what()}}.dump(), "application/json");
    }
  });
  svr.Post("/video", [pipeline, &generation_mutex](const httplib::Request &request,
                                httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      auto req = std::make_shared<VideoRequest>();
      req->prompt = json.value("prompt", std::string());
      req->negative_prompt = json.value("negative_prompt", std::string());
      req->width = json.value("width", 832);
      req->height = json.value("height", 480);
      req->frames = json.value("frames", 121);
      req->fps = json.value("fps", 24);
      req->steps = json.value("steps", 4);
      req->cfg = json.value("cfg", 1.0f);
      req->flow_shift = json.value("flow_shift", 0.0f);
      if (json.contains("seed") && json["seed"].is_number_integer() &&
          json["seed"].get<int64_t>() >= 0) {
        req->seed = json["seed"].get<uint64_t>();
      } else {
        req->seed = std::random_device{}();
      }
      req->sample_method = json.value("sample_method", std::string("lcm"));
      if (json.contains("sigmas"))
        req->sigmas = json["sigmas"].get<std::vector<float>>();
      req->temporal_tiling = json.value("temporal_tiling", true);
      req->tiling_args = json.value(
          "tiling_args",
          std::string("temporal_tile_frames=6,temporal_tile_overlap=2"));
      req->vae_tile_size = json.value("vae_tile_size", 0);
      req->vae_tile_overlap = json.value("vae_tile_overlap", 0.25f);
      req->preview_stride = json.value("show_diffusion_process", false)
                                ? json.value("show_diffusion_stride", 1)
                                : 0;
      req->preview_format = json.value("preview_format", std::string("jpeg"));
      const std::string out = json.value("out", std::string());
      if (req->prompt.empty()) throw std::invalid_argument("Prompt empty");
      if (out.empty()) throw std::invalid_argument("'out' is required");
      // Wan 2.2's VAE downsamples 16x and its DiT patches 2x2.
      // nightmare (041): and at most 4096, and steps at least 1 (a negative reached the engine).
      // nightmare (047): multiples of 16, the 14B's token (Wan 2.1's 8x VAE, 2x2 patches): its native
      // 720p is 1280x720, which 32 refused. The 5B's 32 px grid is the app's (WanVideoNode.TURBO).
      if (req->width < 256 || req->height < 256 || req->width % 16 != 0 ||
          req->height % 16 != 0 || req->width > 4096 || req->height > 4096)
        throw std::invalid_argument("width and height must be multiples of 16, 256 to 4096");
      if (req->steps < 1 || req->steps > 1000)
        throw std::invalid_argument("steps must be between 1 and 1000");
      // nightmare (050): MiniMax-H3 takes 17k+5 frames and sides in multiples of 32.
      if (pipeline->isH3()) {
        if (req->frames < 5 || (req->frames - 5) % 17 != 0)
          throw std::invalid_argument("frames must be 17k+5");
        if (req->width % 32 != 0 || req->height % 32 != 0)
          throw std::invalid_argument("width and height must be multiples of 32");
      } else if (req->frames < 1 || (req->frames - 1) % 4 != 0)
        throw std::invalid_argument("frames must be 4n+1");
      if (json.contains("image")) {
        const std::string dec_str =
            base64_decode(json["image"].get<std::string>());
        const std::vector<uint8_t> dec_buf(dec_str.begin(), dec_str.end());
        int w = 0, h = 0;
        decode_reference_image(dec_buf, req->start_rgb, w, h);
        if (req->start_rgb.empty() || w != req->width || h != req->height)
          throw std::invalid_argument("start image must be width x height");
      }
      // nightmare (033): Wan 2.2 Fun Control. "control_video" is a FILE in the
      // NMV1 layout this endpoint writes ("NMV1", int32 w, h, count, fps, then
      // RGB8 frames): a 49-frame 704x1280 control video is 132 MB, too big for
      // base64 in a request body. "ref_image" is base64 like "image", any size.
      if (json.contains("control_video")) {
        const std::string path = json["control_video"].get<std::string>();
        std::ifstream cv(path, std::ios::binary);
        char magic[4] = {};
        int32_t head[4] = {};
        cv.read(magic, 4);
        cv.read(reinterpret_cast<char *>(head), sizeof(head));
        // nightmare (041): bounded sides too, or `w*h*3*count` wrapped size_t on a corrupt header.
        if (!cv || std::string(magic, 4) != "NMV1" || head[0] <= 0 || head[1] <= 0 ||
            head[0] > 4096 || head[1] > 4096 || head[2] <= 0 || head[2] > 1000)
          throw std::invalid_argument("control_video is not an NMV1 file: " + path);
        const size_t bytes = static_cast<size_t>(head[0]) * head[1] * 3 * head[2];
        req->control_rgb.resize(bytes);
        cv.read(reinterpret_cast<char *>(req->control_rgb.data()),
                static_cast<std::streamsize>(bytes));
        if (!cv) throw std::invalid_argument("control_video is short: " + path);
        req->control_width = head[0];
        req->control_height = head[1];
        req->control_count = head[2];
      }
      if (json.contains("ref_image")) {
        const std::string dec_str = base64_decode(json["ref_image"].get<std::string>());
        const std::vector<uint8_t> dec_buf(dec_str.begin(), dec_str.end());
        decode_reference_image(dec_buf, req->ref_rgb, req->ref_width, req->ref_height);
        if (req->ref_rgb.empty()) throw std::invalid_argument("ref_image is not a picture");
      }
      // nightmare (060): MiniMax-H3 from clip to clip. "keep_latents" names a file this clip's last latents are left in,
      // "continue_latents" one of an earlier clip of the same size: its last "continue_frames" frames, picture and sound,
      // are this clip's first ones again and are held through every step. What is new begins after them.
      req->keep_latents = json.value("keep_latents", std::string());
      req->continue_latents = json.value("continue_latents", std::string());
      req->continue_frames = json.value("continue_frames", 5);
      if (!req->keep_latents.empty() || !req->continue_latents.empty()) {
        if (!pipeline->isH3()) throw std::invalid_argument("this model does not go on from another clip's latents");
        if (req->keep_latents == out || (!req->keep_latents.empty() && req->keep_latents == req->continue_latents))
          throw std::invalid_argument("keep_latents needs a file of its own");
      }
      if (!req->continue_latents.empty()) {
        if (!req->start_rgb.empty())
          throw std::invalid_argument("a clip that goes on from another takes no start image");
        if (req->continue_frames != 5 && req->continue_frames != 22)
          throw std::invalid_argument("continue_frames must be 5 or 22");
        if (req->continue_frames >= req->frames)
          throw std::invalid_argument("a clip must be longer than what it goes on from");
        if (!std::ifstream(req->continue_latents, std::ios::binary))
          throw std::invalid_argument("continue_latents is not there: " + req->continue_latents);
      }
      if (json.contains("loras")) {
        for (const auto &entry : json["loras"]) {
          LoraRef lora;
          if (entry.is_string()) {
            lora.path = entry.get<std::string>();
          } else {
            lora.path = entry.value("path", std::string());
            lora.multiplier = entry.value("multiplier", 1.0f);
          }
          if (lora.path.empty())
            throw std::invalid_argument("lora path must not be empty");
          req->loras.push_back(std::move(lora));
        }
      }
      std::cout << "Video Rcvd: P:" << req->prompt << " Size:" << req->width
                << "x" << req->height << "x" << req->frames
                << " Seed:" << req->seed
                << " I2V:" << !req->start_rgb.empty()
                << " Control:" << req->control_count
                << " Ref:" << !req->ref_rgb.empty()
                << " Continues:" << (req->continue_latents.empty() ? 0 : req->continue_frames) << std::endl;
      res.set_header("Content-Type", "text/event-stream");
      res.set_header("Cache-Control", "no-cache");
      res.set_header("Connection", "keep-alive");
      res.set_chunked_content_provider(
          "text/event-stream",
          [pipeline, req, out, &generation_mutex](intptr_t, httplib::DataSink &sink) -> bool {
            // nightmare (041): delete `out` on failure only if THIS request opened it. An engine
            // that failed to load, or a client gone before frame 0, removed whatever file was
            // already at that path.
            bool opened = false;
            try {
              std::lock_guard<std::mutex> generation_lock(generation_mutex);
              // nightmare (051): a pause left set by a client that went away never holds the next clip.
              g_video_paused.store(false);
              std::ofstream file;
              auto result = pipeline->generateVideo(
                  *req,
                  [&sink, &req](int s, int t, const std::string &img) {
                    // nightmare (051): the battery-heat pause, between steps.
                    for (int waited = 0; g_video_paused.load(); ++waited) {
                      if (waited % 10 == 0) {
                        const std::string hb = "event: progress\ndata: " +
                            nlohmann::json{{"type", "progress"}, {"step", s}, {"total_steps", t}, {"paused", true}}.dump() + "\n\n";
                        if (!sink.is_writable() || !sink.write(hb.c_str(), hb.size()))
                          throw std::runtime_error("Client disconnected, generation aborted");
                      }
                      std::this_thread::sleep_for(std::chrono::milliseconds(500));
                    }
                    nlohmann::json p = {
                        {"type", "progress"}, {"step", s}, {"total_steps", t}};
                    if (!img.empty()) {
                      p["image"] = img;
                      p["format"] = req->preview_format;
                    }
                    std::string ev =
                        "event: progress\ndata: " + p.dump() + "\n\n";
                    if (!sink.is_writable() ||
                        !sink.write(ev.c_str(), ev.size()))
                      throw std::runtime_error(
                          "Client disconnected, generation aborted");
                  },
                  [&file, &out, &req, &opened](int index, int count, const uint8_t *rgb,
                                      int w, int h) {
                    if (index == 0) {
                      file.open(out, std::ios::binary | std::ios::trunc);
                      opened = true;
                      if (!file) throw std::runtime_error("cannot write " + out);
                      const int32_t header[4] = {w, h, count, req->fps};
                      file.write("NMV1", 4);
                      file.write(reinterpret_cast<const char *>(header),
                                 sizeof(header));
                    }
                    file.write(reinterpret_cast<const char *>(rgb),
                               static_cast<std::streamsize>(w) * h * 3);
                    if (!file) throw std::runtime_error("short write to " + out);
                  });
              file.close();
              if (!file) throw std::runtime_error("cannot finish " + out);
              // nightmare (050): a soundtrack goes to "<out>.pcm": "NMA1", int32 little-endian sample rate,
              // channels, then int64 sample frames, then the float32 samples interleaved by channel.
              std::string audio_path;
              if (!result.audio.empty() && result.audio_channels > 0) {
                audio_path = out + ".pcm";
                std::ofstream af(audio_path, std::ios::binary | std::ios::trunc);
                const int32_t ah[2] = {result.audio_sample_rate, result.audio_channels};
                const int64_t frames_n =
                    static_cast<int64_t>(result.audio.size() / static_cast<size_t>(result.audio_channels));
                af.write("NMA1", 4);
                af.write(reinterpret_cast<const char *>(ah), sizeof(ah));
                af.write(reinterpret_cast<const char *>(&frames_n), sizeof(frames_n));
                af.write(reinterpret_cast<const char *>(result.audio.data()),
                         static_cast<std::streamsize>(result.audio.size() * sizeof(float)));
                af.close();
                if (!af) throw std::runtime_error("cannot write " + audio_path);
              }
              nlohmann::json c = {
                  {"type", "complete"},
                  {"path", out},
                  {"frames", result.frames},
                  {"width", result.width},
                  {"height", result.height},
                  {"fps", req->fps},
                  {"seed", req->seed},
                  {"generation_time_ms", result.generation_time_ms},
                  {"first_step_time_ms", result.first_step_time_ms}};
              if (!audio_path.empty()) {
                c["audio_path"] = audio_path;
                c["audio_sample_rate"] = result.audio_sample_rate;
                c["audio_channels"] = result.audio_channels;
              }
              // Only when it is there: the engine does not fail a finished clip over it.
              if (!req->keep_latents.empty() && std::ifstream(req->keep_latents, std::ios::binary))
                c["latents_path"] = req->keep_latents;
              if (!req->continue_latents.empty()) c["continued_frames"] = req->continue_frames;
              std::string ev = "event: complete\ndata: " + c.dump() + "\n\n";
              sink.write(ev.c_str(), ev.size());
              sink.done();
              return true;
            } catch (const std::exception &e) {
              if (opened) std::remove(out.c_str());
              nlohmann::json err = {{"type", "error"}, {"message", e.what()}};
              std::string ev = "event: error\ndata: " + err.dump() + "\n\n";
              sink.write(ev.c_str(), ev.size());
              sink.done();
              return false;
            }
          });
    } catch (const std::invalid_argument &e) {
      nlohmann::json err = {
          {"error",
           {{"message", "Invalid Arg: " + std::string(e.what())},
            {"type", "request_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    } catch (const std::exception &e) {
      nlohmann::json err = {
          {"error",
           {{"message", "Server Err: " + std::string(e.what())},
            {"type", "server_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    }
  });
}

#endif  // VIDEOENDPOINT_HPP
