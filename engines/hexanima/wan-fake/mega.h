#pragma once
#define mega_URI "file:///libmega_skel.so"
int mega_open(const char* uri, remote_handle64* h); int mega_close(remote_handle64 h);
int mega_block(remote_handle64 h, const int* meta, int nmeta, int wfd, int bfd, const uint8_t* mod, int modlen, int* times, int ntimes, int* rc);
