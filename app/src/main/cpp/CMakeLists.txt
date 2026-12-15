cmake_minimum_required(VERSION 3.22.1)
project(deckpty C)
add_library(deckpty SHARED pty.c)
target_link_libraries(deckpty log)
