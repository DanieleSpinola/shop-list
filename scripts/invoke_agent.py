#!/usr/bin/env python3
import argparse
import subprocess
import os
import sys

def run_agent(agent_name, prompt, max_turns=8):
    # Mapping agents to their dedicated subdirectories
    workspace_map = {
        "web": "web",
        "mobile": "mobile",
        "backend": "backend",
        "qa": "qa"
    }
    
    if agent_name not in workspace_map:
        print(f"Error: Unknown agent '{agent_name}'")
        sys.exit(1)
        
    target_dir = workspace_map[agent_name]
    
    if not os.path.exists(target_dir):
        print(f"Error: Directory '{target_dir}' does not exist.")
        sys.exit(1)
        
    print(f"\n⚡ [Lead -> {agent_name.upper()}] Invoking agent in './{target_dir}'...")
    
    # Run Claude Code headless inside the specific agent's workspace directory
    cmd = [
        "claude", 
        "-p", prompt, 
        "--max-turns", str(max_turns),
        "--dangerously-skip-permissions"
    ]
    
    try:
        # Stream sub-agent progress to main console
        result = subprocess.run(
            cmd, 
            cwd=target_dir, 
            text=True, 
            capture_output=False,
            check=True
        )
        print(f"✅ [{agent_name.upper()}] Task execution finished.")
        return True
    except subprocess.CalledProcessError as e:
        print(f"❌ [{agent_name.upper()}] Agent execution failed with exit code {e.returncode}.")
        return False

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Headless Claude Code Swarm Runner")
    parser.add_argument("--agent", required=True, choices=["web", "mobile", "backend", "qa"])
    parser.add_argument("--prompt", required=True, help="Task prompt for the target agent")
    parser.add_argument("--turns", type=int, default=8, help="Maximum agent turns")
    
    args = parser.parse_args()
    success = run_agent(args.agent, args.prompt, args.turns)
    sys.exit(0 if success else 1)
