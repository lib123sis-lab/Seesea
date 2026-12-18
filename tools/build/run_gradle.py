#!/usr/bin/env python3
"""Run Gradle with the current environment proxy and an explicit JDK/SDK."""
import os,sys,subprocess,urllib.parse
proxy=urllib.parse.urlparse(os.environ.get('HTTPS_PROXY',''))
args=[]
if proxy.hostname:
 for protocol in ('http','https'):
  args += [f'-D{protocol}.proxyHost={proxy.hostname}',f'-D{protocol}.proxyPort={proxy.port or 80}']
trust=os.environ.get('BUILD_TRUST_STORE')
if trust: args += [f'-Djavax.net.ssl.trustStore={trust}','-Djavax.net.ssl.trustStorePassword=changeit']
os.environ['JAVA_TOOL_OPTIONS']=' '.join(args)
os.environ['GRADLE_OPTS']=' '.join(args)
sys.exit(subprocess.call([os.environ.get('GRADLE_BIN','gradle'),*sys.argv[1:],'--no-daemon','--console=plain']))
