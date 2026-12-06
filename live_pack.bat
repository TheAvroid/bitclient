@echo off
rem BitClient live ASSETS: regenerate voxel assets into the folder pack resourcepacks/bitclient-live, then turn it on in
rem the RUNNING game and reload resources (F3+T) over JDWP 5005 -- see hotswap\LivePack.java. Code goes via hotswap.bat;
rem install.bat (game closed) puts the same assets in the jar.
rem   live_pack.bat                -> just turn on / reload the pack
rem   live_pack.bat torch redstone -> run tools\vox_assets.py torch redstone live first
setlocal
set "JAVA_HOME=C:\Program Files\Java\jdk-25.0.3"
if not "%~1"=="" (
  py -3.13 -I "%~dp0..\tools\vox_assets.py" %* live
  if errorlevel 1 (echo ASSETS FAILED & exit /b 1)
)
"%JAVA_HOME%\bin\java.exe" "%~dp0hotswap\LivePack.java" 5005
